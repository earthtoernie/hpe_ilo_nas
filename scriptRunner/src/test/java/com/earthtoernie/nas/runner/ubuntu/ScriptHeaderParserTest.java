package com.earthtoernie.nas.runner.ubuntu;

import com.earthtoernie.nas.runner.config.RunnerProfileConfig;
import com.earthtoernie.nas.runner.model.ConventionToken;
import com.earthtoernie.nas.runner.model.RemoteScriptDescriptor;
import com.earthtoernie.nas.runner.model.ScriptCategory;
import com.earthtoernie.nas.runner.model.ScriptDescriptionReport;
import com.earthtoernie.nas.runner.model.ScriptExitCode;
import com.earthtoernie.nas.runner.model.TargetDrive;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class ScriptHeaderParserTest {

    @Test
    void parsesAllBundledFilenameConventionScriptsAndIgnoresHelperLibrary() throws Exception {
        List<RemoteScriptDescriptor> parsed = new ArrayList<>();

        for (String fileName : UbuntuConventionScriptBackend.BUNDLED_SCRIPT_FILES) {
            String resPath = "/universal/" + fileName;
            try (InputStream in = UbuntuConventionScriptBackend.class.getResourceAsStream(resPath)) {
                assertNotNull(in, "Missing bundled resource: " + resPath);
                String content = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                Optional<RemoteScriptDescriptor> opt = ScriptHeaderParser.parseDescriptor(
                        "/home/administrator/scripts/" + fileName,
                        fileName,
                        content
                );
                if ("_lib_nas.sh".equals(fileName)) {
                    assertTrue(opt.isEmpty(), "_lib_nas.sh starts with '_' and must stay hidden from menu");
                } else {
                    assertTrue(opt.isPresent(), "Expected valid convention descriptor for " + fileName);
                    parsed.add(opt.get());
                }
            }
        }

        assertEquals(9, parsed.size());

        RemoteScriptDescriptor first = parsed.getFirst();
        assertEquals("unlock-nasdrive", first.id());
        assertEquals(ScriptCategory.UNLOCK, first.category());
        assertEquals(TargetDrive.NAS_DATA, first.targetDrive());
        assertTrue(first.needsSudo());
        assertTrue(first.needsLuks());
        assertEquals(List.of(ConventionToken.ISADMIN, ConventionToken.HDDKEY1, ConventionToken.HDDSN1),
                first.conventionTokens());
        assertEquals(List.of(ConventionToken.HDDKEY1), first.luksKeyOrder());

        // Verify the dual-drive unlock script with "isadmin_hddkey1_hddsn1_hddsn2_hddkey2"
        RemoteScriptDescriptor dualUnlock = parsed.get(2);
        assertEquals("20_isadmin_hddkey1_hddsn1_hddsn2_hddkey2__unlock-all-drives.sh", dualUnlock.fileName());
        assertEquals(
                List.of(ConventionToken.ISADMIN, ConventionToken.HDDKEY1, ConventionToken.HDDSN1,
                        ConventionToken.HDDSN2, ConventionToken.HDDKEY2),
                dualUnlock.conventionTokens()
        );
        assertEquals(List.of(ConventionToken.HDDKEY1, ConventionToken.HDDKEY2), dualUnlock.luksKeyOrder());
        assertEquals(TargetDrive.ALL, dualUnlock.targetDrive());
    }

    @Test
    void parsesAndDescribesPureFilenameWithoutCommentHeaders() {
        String sample = "isadmin_hddkey1_hddsn1_hddsn2_hddkey2_unlock_both.sh";
        Optional<RemoteScriptDescriptor> opt = ScriptHeaderParser.parseDescriptor(
                "/home/administrator/scripts/" + sample, sample, "#!/bin/bash\necho hi\n");
        assertTrue(opt.isPresent());
        RemoteScriptDescriptor d = opt.get();
        assertEquals("Unlock Both", d.name());
        assertEquals(ScriptCategory.UNLOCK, d.category());
        assertTrue(d.needsSudo());
        assertEquals(List.of(ConventionToken.HDDKEY1, ConventionToken.HDDKEY2), d.luksKeyOrder());

        RunnerProfileConfig sampleProfile = new RunnerProfileConfig(
                RunnerProfileConfig.DEFAULT_BACKEND_ID,
                RunnerProfileConfig.DEFAULT_SCRIPT_DIR,
                "/dev/disk/by-id/ata-Example_Primary_4TB_SSD",
                "nasdrive",
                "/mnt/nasdrive",
                "/dev/disk/by-id/ata-Example_Backup_4TB_SSD",
                "backupdrive",
                "/mnt/backupdrive",
                "nasuser"
        );
        ScriptDescriptionReport report = ScriptHeaderParser.describeFilename(
                "isadmin_hddkey1_hddsn1_hddsn2_hddkey2",
                null,
                sampleProfile
        );
        assertEquals(5, report.recognizedTokens().size());
        assertEquals(3, report.stdinLinesInOrder().size());
        String formatted = report.formatFullExplanation();
        assertTrue(formatted.contains("isadmin"));
        assertTrue(formatted.contains("hddkey1"));
        assertTrue(formatted.contains("hddkey2"));
        assertTrue(formatted.contains("HDD_SN1"));
        assertTrue(formatted.contains("HDD_SN2"));
    }

    @Test
    void parsesStructuredStatusTrailerAndMapsConfirmationExitCodes() {
        String output = """
                Unlocking LUKS volume...
                [OK] nasdrive unlocked and mounted at /mnt/nasdrive
                @NAS_STATUS:code=10;outcome=UNLOCKED;message=nasdrive unlocked and mounted at /mnt/nasdrive
                """;

        Optional<ScriptHeaderParser.ParsedStatusLine> trailer = ScriptHeaderParser.parseStatusTrailer(output);
        assertTrue(trailer.isPresent());
        assertEquals(10, trailer.get().code());
        assertEquals("UNLOCKED", trailer.get().outcome());
        assertEquals("nasdrive unlocked and mounted at /mnt/nasdrive", trailer.get().message());
        assertEquals(ScriptExitCode.OK_UNLOCKED, ScriptExitCode.fromExitCode(trailer.get().code()));
        assertTrue(ScriptExitCode.fromExitCode(14).success());
        assertFalse(ScriptExitCode.fromExitCode(22).success());
    }
}

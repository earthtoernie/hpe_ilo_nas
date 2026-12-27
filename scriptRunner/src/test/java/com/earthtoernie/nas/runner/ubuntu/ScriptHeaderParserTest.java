package com.earthtoernie.nas.runner.ubuntu;

import com.earthtoernie.nas.runner.model.RemoteScriptDescriptor;
import com.earthtoernie.nas.runner.model.ScriptCategory;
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
    void parsesAllBundledUniversalConventionScriptsAndIgnoresHelperLibrary() throws Exception {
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
                    assertTrue(opt.isEmpty(), "_lib_nas.sh has no @NAS-SCRIPT-META and must stay hidden from menu");
                } else {
                    assertTrue(opt.isPresent(), "Expected valid @NAS-SCRIPT-META in " + fileName);
                    parsed.add(opt.get());
                }
            }
        }

        assertEquals(9, parsed.size());

        RemoteScriptDescriptor first = parsed.getFirst();
        assertEquals("unlock-nas-drive", first.id());
        assertEquals(ScriptCategory.UNLOCK, first.category());
        assertEquals(TargetDrive.NAS_DATA, first.targetDrive());
        assertTrue(first.needsSudo());
        assertTrue(first.needsLuks());
        assertEquals(List.of("NAS_DATA_DRIVE", "NAS_DATA_MAPPER", "NAS_DATA_MOUNT"), first.requiredEnvVars());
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

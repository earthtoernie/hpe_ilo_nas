package com.earthtoernie.nas.runner.desktop;

import com.earthtoernie.nas.runner.config.RunnerProfileConfig;
import com.earthtoernie.nas.runner.model.ConventionToken;
import com.earthtoernie.nas.runner.model.RemoteScriptDescriptor;
import com.earthtoernie.nas.runner.model.ScriptExecutionResult;
import com.earthtoernie.nas.runner.model.ScriptExitCode;
import com.earthtoernie.nas.runner.ubuntu.ScriptHeaderParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LocalDesktopScriptRunnerTest {

    @Test
    void discoversAllRootlessDesktopScriptsWithoutSudo(@TempDir Path tempDir) throws Exception {
        LocalDesktopScriptRunner runner = new LocalDesktopScriptRunner(tempDir.resolve("desktop-scripts"));
        List<RemoteScriptDescriptor> scripts = runner.discoverLocalScripts();

        assertEquals(6, scripts.size());
        for (RemoteScriptDescriptor d : scripts) {
            assertTrue(d.localExecution(), "Expected localExecution=true on " + d.fileName());
            assertFalse(d.needsSudo(), "Desktop scripts must avoid sudo by default: " + d.fileName());
            assertTrue(d.conventionTokens().contains(ConventionToken.LOCAL));
            assertTrue(d.conventionTokens().contains(ConventionToken.SMBUSER));
        }
    }

    @Test
    void executesLocalScriptWithStdinRedactionAndStatusConfirmation(@TempDir Path tempDir) throws Exception {
        Path dir = tempDir.resolve("custom-local");
        Files.createDirectories(dir);

        Path mockScript = dir.resolve("60_local_smbuser__mount-mock-share.sh");
        Files.writeString(mockScript, """
                #!/usr/bin/env bash
                # @name: Mock Local Mount
                IFS= read -r pw || true
                echo "Received auth for $SMB_USER@$NAS_SMB_HOST (pw=$pw)"
                echo "@NAS_STATUS:code=10;outcome=UNLOCKED;message=Mounted mock share cleanly"
                exit 10
                """, StandardCharsets.UTF_8);

        RemoteScriptDescriptor desc = ScriptHeaderParser.parseDescriptor(
                mockScript.toString(),
                mockScript.getFileName().toString(),
                Files.readString(mockScript)
        ).orElseThrow();

        LocalDesktopScriptRunner runner = new LocalDesktopScriptRunner(dir);
        StringBuilder streamed = new StringBuilder();
        String secret = "SuperSecretSmbPass42!";
        ScriptExecutionResult res = runner.executeLocalScript(
                desc,
                "nas.localdomain",
                RunnerProfileConfig.defaults(),
                secret,
                streamed::append,
                () -> false
        );

        assertTrue(res.succeeded());
        assertEquals(10, res.rawExitCode());
        assertEquals(ScriptExitCode.OK_UNLOCKED, res.status());
        assertEquals("Mounted mock share cleanly", res.summaryMessage());
        assertFalse(res.fullOutput().contains(secret), "Secret must never leak into captured output");
        assertFalse(streamed.toString().contains(secret), "Secret must never leak into live output");
        assertTrue(res.fullOutput().contains("nasuser@nas.localdomain"));
    }
}

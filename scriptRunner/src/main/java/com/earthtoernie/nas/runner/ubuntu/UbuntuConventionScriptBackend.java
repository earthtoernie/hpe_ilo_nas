package com.earthtoernie.nas.runner.ubuntu;

import com.earthtoernie.ilo.ssh.AnsiStreamSanitizer;
import com.earthtoernie.ilo.ssh.SshConnectionConfig;
import com.earthtoernie.ilo.ssh.SshSessionFactory;
import com.earthtoernie.nas.runner.config.RunnerProfileConfig;
import com.earthtoernie.nas.runner.model.ConventionToken;
import com.earthtoernie.nas.runner.model.DriveLockStatus;
import com.earthtoernie.nas.runner.model.RemoteScriptDescriptor;
import com.earthtoernie.nas.runner.model.RunnerSecrets;
import com.earthtoernie.nas.runner.model.ScriptExecutionResult;
import com.earthtoernie.nas.runner.model.ScriptExitCode;
import com.earthtoernie.nas.runner.spi.NasScriptBackend;
import com.jcraft.jsch.ChannelExec;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Session;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Ubuntu LUKS + Samba + Rsync implementation of {@link NasScriptBackend} following
 * {@code internal/SCRIPT_CONVENTION.md}.
 */
public class UbuntuConventionScriptBackend implements NasScriptBackend {

    public static final List<String> BUNDLED_SCRIPT_FILES = List.of(
            "_lib_nas.sh",
            "10_isadmin_hddkey1_hddsn1__unlock-nasdrive.sh",
            "15_isadmin_hddkey2_hddsn2__unlock-backupdrive.sh",
            "20_isadmin_hddkey1_hddsn1_hddsn2_hddkey2__unlock-all-drives.sh",
            "30_isadmin_hddsn1_hddsn2_confirm__rsync-stuff.sh",
            "31_isadmin_hddsn1_hddsn2_confirm__rsync-ubuntu-stuff.sh",
            "32_isadmin_hddsn1_hddsn2_confirm__rsync-windows-backup.sh",
            "40_isadmin_hddsn2__unmount-backupdrive.sh",
            "45_isadmin_hddsn1_confirm__unmount-nasdrive.sh",
            "50_isadmin_hddsn1_hddsn2_confirm__lock-all-drives.sh"
    );

    private static final List<String> LEGACY_PRE_CONVENTION_FILES = List.of(
            "10_unlock_nasdrive.sh",
            "15_unlock_backupdrive.sh",
            "20_unlock_all_drives.sh",
            "30_rsync_stuff.sh",
            "31_rsync_ubuntu_stuff.sh",
            "32_rsync_windows_backup.sh",
            "40_unmount_backupdrive.sh",
            "45_unmount_nasdrive.sh",
            "50_lock_all_drives.sh"
    );

    private static final String FILE_MARKER = "===NAS_SCRIPT_FILE:";

    @Override
    public String backendId() {
        return RunnerProfileConfig.DEFAULT_BACKEND_ID;
    }

    @Override
    public String displayName() {
        return "Ubuntu LUKS + Samba + Rsync Convention";
    }

    @Override
    public List<RemoteScriptDescriptor> discoverScripts(
            SshConnectionConfig sshConfig,
            RunnerProfileConfig profile
    ) throws IOException {
        String dir = profile.remoteScriptDir();
        String cmd = "if [ -d " + shQuote(dir) + " ]; then "
                + "for f in " + shQuote(dir) + "/*.sh; do "
                + "[ -f \"$f\" ] || continue; "
                + "echo \"" + FILE_MARKER + "$f\"; "
                + "head -n 35 \"$f\"; "
                + "done; fi";

        ExecCapture cap = runQuickExec(sshConfig, cmd, null, 20_000);
        List<RemoteScriptDescriptor> found = new ArrayList<>();

        String currentPath = null;
        StringBuilder currentContent = new StringBuilder();
        for (String line : cap.stdout().lines().toList()) {
            if (line.startsWith(FILE_MARKER)) {
                if (currentPath != null) {
                    addParsedIfPresent(found, currentPath, currentContent.toString());
                }
                currentPath = line.substring(FILE_MARKER.length()).trim();
                currentContent.setLength(0);
            } else if (currentPath != null) {
                currentContent.append(line).append('\n');
            }
        }
        if (currentPath != null) {
            addParsedIfPresent(found, currentPath, currentContent.toString());
        }

        found.sort(Comparator.comparingInt(RemoteScriptDescriptor::order)
                .thenComparing(RemoteScriptDescriptor::fileName));
        return found;
    }

    private static void addParsedIfPresent(List<RemoteScriptDescriptor> out, String remotePath, String headerText) {
        int slash = remotePath.lastIndexOf('/');
        String fileName = slash >= 0 ? remotePath.substring(slash + 1) : remotePath;
        ScriptHeaderParser.parseDescriptor(remotePath, fileName, headerText).ifPresent(out::add);
    }

    @Override
    public List<DriveLockStatus> probeDriveStatuses(
            SshConnectionConfig sshConfig,
            RunnerProfileConfig profile
    ) throws IOException {
        String probeCmd = buildSingleDriveProbe("DATA", profile.dataDriveDevice(), profile.dataDriveMapper(), profile.dataDriveMount())
                + " ; "
                + buildSingleDriveProbe("BACKUP", profile.backupDriveDevice(), profile.backupDriveMapper(), profile.backupDriveMount());

        ExecCapture cap = runQuickExec(sshConfig, probeCmd, null, 15_000);
        List<DriveLockStatus> results = new ArrayList<>();
        for (String line : cap.stdout().lines().toList()) {
            if (!line.startsWith("@DRIVE_PROBE:")) {
                continue;
            }
            String[] parts = line.substring("@DRIVE_PROBE:".length()).split("\\|", -1);
            if (parts.length < 5) {
                continue;
            }
            String tag = parts[0];
            boolean devOk = "1".equals(parts[1]);
            boolean mapperOk = "1".equals(parts[2]);
            boolean mountedOk = "1".equals(parts[3]);
            String usage = parts[4].trim();

            if ("DATA".equals(tag)) {
                results.add(new DriveLockStatus(
                        "Primary NAS Drive",
                        "NAS_DATA_DRIVE",
                        profile.dataDriveDevice(),
                        profile.dataDriveMapper(),
                        profile.dataDriveMount(),
                        devOk,
                        mapperOk,
                        mountedOk,
                        usage
                ));
            } else if ("BACKUP".equals(tag)) {
                results.add(new DriveLockStatus(
                        "Backup NAS Drive",
                        "NAS_BACKUP_DRIVE",
                        profile.backupDriveDevice(),
                        profile.backupDriveMapper(),
                        profile.backupDriveMount(),
                        devOk,
                        mapperOk,
                        mountedOk,
                        usage
                ));
            }
        }
        return results;
    }

    private static String buildSingleDriveProbe(String tag, String dev, String mapper, String mnt) {
        String qDev = shQuote(dev);
        String qMap = shQuote("/dev/mapper/" + mapper);
        String qMnt = shQuote(mnt);
        return "d=0; m=0; mp=0; u=''; "
                + "[ -e " + qDev + " ] && d=1; "
                + "[ -e " + qMap + " ] && m=1; "
                + "if mountpoint -q " + qMnt + " 2>/dev/null; then mp=1; "
                + "u=$(df -h --output=used,size,pcent " + qMnt + " 2>/dev/null | tail -n 1 | tr -s ' '); fi; "
                + "printf '@DRIVE_PROBE:%s|%s|%s|%s|%s\\n' " + shQuote(tag) + " \"$d\" \"$m\" \"$mp\" \"$u\"";
    }

    @Override
    public RunnerProfileConfig pullRemoteDrivesEnv(
            SshConnectionConfig sshConfig,
            RunnerProfileConfig current
    ) throws IOException {
        ExecCapture cap = runQuickExec(sshConfig,
                "cat \"$HOME/.config/nas-scripts/drives.env\" 2>/dev/null || true", null, 15_000);
        return RunnerProfileConfig.mergeFromDrivesEnvText(current, cap.stdout());
    }

    @Override
    public void pushRemoteDrivesEnv(
            SshConnectionConfig sshConfig,
            RunnerProfileConfig profile
    ) throws IOException {
        byte[] content = profile.toDrivesEnvFileContent().getBytes(StandardCharsets.UTF_8);
        runQuickExec(sshConfig,
                "mkdir -p \"$HOME/.config/nas-scripts\" && cat > \"$HOME/.config/nas-scripts/drives.env\" && chmod 600 \"$HOME/.config/nas-scripts/drives.env\"",
                content,
                15_000);
    }

    @Override
    public int deployBundledScripts(
            SshConnectionConfig sshConfig,
            RunnerProfileConfig profile,
            Consumer<String> onLog
    ) throws IOException {
        Session session = openConnectedSession(sshConfig);
        try {
            String dir = profile.remoteScriptDir();
            if (onLog != null) {
                onLog.accept("Writing ~/.config/nas-scripts/drives.env and preparing " + dir + "...");
            }
            StringBuilder cleanupLegacy = new StringBuilder();
            for (String oldName : LEGACY_PRE_CONVENTION_FILES) {
                String oldPath = dir.endsWith("/") ? dir + oldName : dir + "/" + oldName;
                cleanupLegacy.append("rm -f ").append(shQuote(oldPath)).append("; ");
            }

            boolean hasConfiguredDrives = !profile.dataDriveDevice().isBlank() || !profile.backupDriveDevice().isBlank();
            if (hasConfiguredDrives) {
                runOnSession(session,
                        "mkdir -p \"$HOME/.config/nas-scripts\" " + shQuote(dir)
                                + " && " + cleanupLegacy
                                + "cat > \"$HOME/.config/nas-scripts/drives.env\""
                                + " && chmod 600 \"$HOME/.config/nas-scripts/drives.env\"",
                        profile.toDrivesEnvFileContent().getBytes(StandardCharsets.UTF_8),
                        15_000);
            } else {
                // Preserve any existing host drives.env when local drive device fields are blank
                runOnSession(session,
                        "mkdir -p \"$HOME/.config/nas-scripts\" " + shQuote(dir)
                                + " && " + cleanupLegacy
                                + "if [ ! -f \"$HOME/.config/nas-scripts/drives.env\" ]; then "
                                + "cat > \"$HOME/.config/nas-scripts/drives.env\" && chmod 600 \"$HOME/.config/nas-scripts/drives.env\"; "
                                + "fi",
                        profile.toDrivesEnvFileContent().getBytes(StandardCharsets.UTF_8),
                        15_000);
            }

            int deployed = 0;
            for (String fileName : BUNDLED_SCRIPT_FILES) {
                String resourcePath = "/universal/" + fileName;
                byte[] scriptBytes;
                try (InputStream res = UbuntuConventionScriptBackend.class.getResourceAsStream(resourcePath)) {
                    if (res == null) {
                        throw new IOException("Bundled script resource missing on classpath: " + resourcePath);
                    }
                    scriptBytes = res.readAllBytes();
                }
                String targetPath = dir.endsWith("/") ? dir + fileName : dir + "/" + fileName;
                runOnSession(session,
                        "cat > " + shQuote(targetPath) + " && chmod 755 " + shQuote(targetPath),
                        scriptBytes,
                        15_000);
                deployed++;
                if (onLog != null) {
                    onLog.accept("Deployed " + targetPath);
                }
            }
            return deployed;
        } finally {
            session.disconnect();
        }
    }

    @Override
    public ScriptExecutionResult executeScript(
            RemoteScriptDescriptor script,
            SshConnectionConfig sshConfig,
            RunnerProfileConfig profile,
            RunnerSecrets secrets,
            Consumer<String> onLiveOutput,
            BooleanSupplier cancelled
    ) throws IOException {
        if (script.needsSudo() && !secrets.hasSudoPassword()) {
            throw new IOException("Script '" + script.name()
                    + "' requires administrator sudo password (configure NAS/iLO password in Connection & Secrets).");
        }
        if (script.needsLuks() && !secrets.hasLuksPassphrase()) {
            throw new IOException("Script '" + script.name()
                    + "' requires the LUKS disk unlock passphrase (configure in Connection & Secrets).");
        }

        Map<String, String> envMap = profile.toEnvMap();
        for (String reqKey : script.requiredEnvVars()) {
            String val = envMap.getOrDefault(reqKey, "");
            if (val.isBlank()) {
                return new ScriptExecutionResult(
                        script,
                        ScriptExitCode.ERR_ENV_MISSING.code(),
                        ScriptExitCode.ERR_ENV_MISSING,
                        "ERR_ENV_MISSING",
                        "Required drive variable " + reqKey + " is blank in Script Runner settings.",
                        "",
                        0L
                );
            }
        }

        StringBuilder envAssign = new StringBuilder("env ");
        for (Map.Entry<String, String> entry : envMap.entrySet()) {
            envAssign.append(entry.getKey()).append('=').append(shQuote(entry.getValue())).append(' ');
        }
        String innerCmd = envAssign + "bash " + shQuote(script.remotePath());
        String fullCmd = (script.needsSudo() ? "sudo -S -p '' " + innerCmd : innerCmd) + " 2>&1";

        long startedAt = System.currentTimeMillis();
        Session session = openConnectedSession(sshConfig);
        ChannelExec channel = null;
        try {
            channel = (ChannelExec) session.openChannel("exec");
            // Explicitly disable PTY so stdin sudo/LUKS secrets are never echoed back!
            channel.setPty(false);
            channel.setCommand(fullCmd);

            InputStream stdout = channel.getInputStream();
            OutputStream stdin = channel.getOutputStream();
            channel.connect(sshConfig.connectTimeoutMs());

            // Deliver secrets over non-echoed stdin pipe in exact filename token order and close stdin
            if (script.needsSudo()) {
                stdin.write((secrets.sudoPassword() + "\n").getBytes(StandardCharsets.UTF_8));
            }
            if (!script.luksKeyOrder().isEmpty()) {
                for (ConventionToken keyTok : script.luksKeyOrder()) {
                    stdin.write((secrets.luksPassphraseFor(keyTok) + "\n").getBytes(StandardCharsets.UTF_8));
                }
            } else if (script.needsLuks()) {
                stdin.write((secrets.luksPassphrase() + "\n").getBytes(StandardCharsets.UTF_8));
            }
            stdin.flush();
            stdin.close();

            AnsiStreamSanitizer outSanitizer = new AnsiStreamSanitizer();
            StringBuilder fullLog = new StringBuilder();
            byte[] buf = new byte[4096];

            while (true) {
                if (cancelled != null && cancelled.getAsBoolean()) {
                    channel.disconnect();
                    long elapsed = System.currentTimeMillis() - startedAt;
                    return new ScriptExecutionResult(
                            script,
                            ScriptExitCode.ERR_CANCELLED.code(),
                            ScriptExitCode.ERR_CANCELLED,
                            "CANCELLED",
                            "Cancelled '" + script.name() + "'",
                            fullLog.toString(),
                            elapsed
                    );
                }

                boolean readAny = false;
                while (stdout.available() > 0) {
                    int n = stdout.read(buf);
                    if (n <= 0) break;
                    readAny = true;
                    appendRedacted(outSanitizer.acceptBytes(buf, 0, n), secrets, fullLog, onLiveOutput);
                }

                if (channel.isClosed()) {
                    while (stdout.available() > 0) {
                        int n = stdout.read(buf);
                        if (n <= 0) break;
                        appendRedacted(outSanitizer.acceptBytes(buf, 0, n), secrets, fullLog, onLiveOutput);
                    }
                    break;
                }

                if (!readAny) {
                    try {
                        Thread.sleep(40);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw new IOException("Interrupted while running script " + script.fileName(), ie);
                    }
                }
            }

            int rawExit = channel.getExitStatus();
            long elapsed = System.currentTimeMillis() - startedAt;
            String captured = fullLog.toString();

            Optional<ScriptHeaderParser.ParsedStatusLine> trailer = ScriptHeaderParser.parseStatusTrailer(captured);
            int effectiveCode = trailer.map(ScriptHeaderParser.ParsedStatusLine::code).orElse(rawExit);
            ScriptExitCode exitEnum = ScriptExitCode.fromExitCode(effectiveCode);
            String outcome = trailer.map(ScriptHeaderParser.ParsedStatusLine::outcome)
                    .filter(s -> !s.isBlank())
                    .orElse(exitEnum.name());
            String summary = trailer.map(ScriptHeaderParser.ParsedStatusLine::message)
                    .filter(s -> !s.isBlank())
                    .orElse(exitEnum.defaultDescription() + " (exit " + rawExit + ")");

            return new ScriptExecutionResult(
                    script,
                    effectiveCode,
                    exitEnum,
                    outcome,
                    summary,
                    captured,
                    elapsed
            );
        } catch (JSchException e) {
            throw new IOException("Failed to execute remote script '" + script.fileName() + "': " + e.getMessage(), e);
        } finally {
            if (channel != null && channel.isConnected()) {
                channel.disconnect();
            }
            session.disconnect();
        }
    }

    private static void appendRedacted(
            String chunk,
            RunnerSecrets secrets,
            StringBuilder fullLog,
            Consumer<String> onLiveOutput
    ) {
        if (chunk == null || chunk.isEmpty()) {
            return;
        }
        String safe = chunk;
        if (secrets.hasSudoPassword()) {
            safe = safe.replace(secrets.sudoPassword(), "********");
        }
        if (secrets.hasLuksPassphrase()) {
            safe = safe.replace(secrets.luksPassphrase(), "********");
        }
        fullLog.append(safe);
        if (onLiveOutput != null) {
            onLiveOutput.accept(safe);
        }
    }

    private record ExecCapture(int exitCode, String stdout, String stderr) {}

    private static Session openConnectedSession(SshConnectionConfig sshConfig) throws IOException {
        try {
            return SshSessionFactory.openSession(sshConfig);
        } catch (JSchException e) {
            throw new IOException("NAS SSH connection failed: " + e.getMessage(), e);
        }
    }

    private static ExecCapture runQuickExec(
            SshConnectionConfig sshConfig,
            String cmd,
            byte[] stdinBytes,
            long timeoutMs
    ) throws IOException {
        Session session = openConnectedSession(sshConfig);
        try {
            return runOnSession(session, cmd, stdinBytes, timeoutMs);
        } finally {
            session.disconnect();
        }
    }

    private static ExecCapture runOnSession(
            Session session,
            String cmd,
            byte[] stdinBytes,
            long timeoutMs
    ) throws IOException {
        ChannelExec ch = null;
        try {
            ch = (ChannelExec) session.openChannel("exec");
            ch.setPty(false);
            ch.setCommand(cmd);
            ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
            ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
            InputStream in = ch.getInputStream();
            ch.setErrStream(errBuf);
            OutputStream out = ch.getOutputStream();
            ch.connect(10_000);

            if (stdinBytes != null && stdinBytes.length > 0) {
                out.write(stdinBytes);
                out.flush();
            }
            out.close();

            byte[] tmp = new byte[4096];
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (System.currentTimeMillis() < deadline) {
                while (in.available() > 0) {
                    int n = in.read(tmp);
                    if (n <= 0) break;
                    outBuf.write(tmp, 0, n);
                }
                if (ch.isClosed()) {
                    while (in.available() > 0) {
                        int n = in.read(tmp);
                        if (n <= 0) break;
                        outBuf.write(tmp, 0, n);
                    }
                    break;
                }
                try {
                    Thread.sleep(30);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Interrupted waiting for remote command.", ie);
                }
            }
            if (!ch.isClosed()) {
                ch.disconnect();
                throw new IOException("Remote SSH command timed out after " + (timeoutMs / 1000) + "s.");
            }
            return new ExecCapture(
                    ch.getExitStatus(),
                    outBuf.toString(StandardCharsets.UTF_8),
                    errBuf.toString(StandardCharsets.UTF_8)
            );
        } catch (JSchException e) {
            throw new IOException("Remote SSH command failed: " + e.getMessage(), e);
        } finally {
            if (ch != null && ch.isConnected()) {
                ch.disconnect();
            }
        }
    }

    static String shQuote(String s) {
        if (s == null) {
            return "''";
        }
        return "'" + s.replace("'", "'\"'\"'") + "'";
    }
}

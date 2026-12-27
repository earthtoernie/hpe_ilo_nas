package com.earthtoernie.nas.runner.desktop;

import com.earthtoernie.ilo.ssh.AnsiStreamSanitizer;
import com.earthtoernie.nas.runner.config.RunnerProfileConfig;
import com.earthtoernie.nas.runner.model.RemoteScriptDescriptor;
import com.earthtoernie.nas.runner.model.ScriptExecutionResult;
import com.earthtoernie.nas.runner.model.ScriptExitCode;
import com.earthtoernie.nas.runner.ubuntu.ScriptHeaderParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Executes local Ubuntu desktop workstation scripts ({@code local} filename convention token),
 * such as mounting and unmounting NAS Samba shares onto {@code ~/nas/<share>} on this PC.
 */
public class LocalDesktopScriptRunner {

    public static final List<String> BUNDLED_DESKTOP_SCRIPTS = List.of(
            "_lib_desktop_smb.sh",
            "60_local_smbuser__mount-smb-stuff.sh",
            "61_local_smbuser__mount-smb-ubuntu-stuff.sh",
            "62_local_smbuser__mount-smb-windows-backup.sh",
            "63_local_smbuser__mount-smb-more-stuff.sh",
            "65_local_smbuser__unmount-smb-stuff.sh",
            "69_local_smbuser__unmount-all-smb.sh"
    );

    private final Path localScriptsDir;

    public LocalDesktopScriptRunner() {
        this(defaultLocalScriptsDir());
    }

    public LocalDesktopScriptRunner(Path localScriptsDir) {
        this.localScriptsDir = localScriptsDir;
    }

    public static Path defaultLocalScriptsDir() {
        String xdgData = System.getenv("XDG_DATA_HOME");
        Path base = (xdgData != null && !xdgData.isBlank())
                ? Path.of(xdgData)
                : Path.of(System.getProperty("user.home"), ".local", "share");
        return base.resolve("hpe-ilo-nas").resolve("desktop-scripts");
    }

    public static Path defaultLocalNasMountRoot() {
        return Path.of(System.getProperty("user.home"), "nas");
    }

    public record LocalSmbMountStatus(List<String> mountedShares, Path shortcutRoot) {
        public boolean anyMounted() {
            return !mountedShares.isEmpty();
        }

        public String badgeText() {
            return anyMounted() ? "MOUNTED (" + mountedShares.size() + ")" : "NOT MOUNTED";
        }

        public String detailText() {
            if (!anyMounted()) {
                return shortcutRoot + "  (double-click a local script to mount)";
            }
            return shortcutRoot + "/{" + String.join(", ", mountedShares) + "}";
        }
    }

    public synchronized void ensureBundledDesktopScriptsInstalled() throws IOException {
        Files.createDirectories(localScriptsDir);
        for (String fileName : BUNDLED_DESKTOP_SCRIPTS) {
            String resPath = "/desktop-client/universal/" + fileName;
            try (InputStream in = LocalDesktopScriptRunner.class.getResourceAsStream(resPath)) {
                if (in == null) {
                    throw new IOException("Missing bundled desktop script resource: " + resPath);
                }
                Path target = localScriptsDir.resolve(fileName);
                Files.write(target, in.readAllBytes());
                try {
                    Files.setPosixFilePermissions(target, PosixFilePermissions.fromString("rwxr-xr-x"));
                } catch (UnsupportedOperationException ignored) {
                }
            }
        }
    }

    public List<RemoteScriptDescriptor> discoverLocalScripts() throws IOException {
        ensureBundledDesktopScriptsInstalled();
        List<RemoteScriptDescriptor> found = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(localScriptsDir, "*.sh")) {
            for (Path p : stream) {
                String fileName = p.getFileName().toString();
                String content = Files.readString(p, StandardCharsets.UTF_8);
                ScriptHeaderParser.parseDescriptor(p.toAbsolutePath().toString(), fileName, content)
                        .ifPresent(found::add);
            }
        }
        found.sort(Comparator.comparingInt(RemoteScriptDescriptor::order)
                .thenComparing(RemoteScriptDescriptor::fileName));
        return found;
    }

    public LocalSmbMountStatus probeLocalSmbMounts(String nasHost) {
        String effectiveHost = (nasHost == null || nasHost.isBlank()) ? "nas.localdomain" : nasHost.trim();
        List<String> mounted = new ArrayList<>();
        Path gvfsDir = resolveCurrentUserGvfsDir();
        if (gvfsDir != null && Files.isDirectory(gvfsDir)) {
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(gvfsDir, "smb-share:*")) {
                for (Path entry : ds) {
                    String name = entry.getFileName().toString();
                    if (!name.contains("server=" + effectiveHost) && !name.contains("share=")) {
                        continue;
                    }
                    String share = extractGvfsParam(name, "share=");
                    if (!share.isEmpty() && !mounted.contains(share)) {
                        mounted.add(share);
                    }
                }
            } catch (IOException ignored) {
            }
        }
        mounted.sort(String::compareTo);
        return new LocalSmbMountStatus(mounted, defaultLocalNasMountRoot());
    }

    public ScriptExecutionResult executeLocalScript(
            RemoteScriptDescriptor script,
            String nasHost,
            RunnerProfileConfig profile,
            String smbPassword,
            Consumer<String> onLiveOutput,
            BooleanSupplier cancelled
    ) throws IOException {
        ensureBundledDesktopScriptsInstalled();
        Path scriptPath = Path.of(script.remotePath());
        if (!Files.isRegularFile(scriptPath)) {
            throw new IOException("Local desktop script not found: " + scriptPath);
        }

        long startedAt = System.currentTimeMillis();
        ProcessBuilder pb = new ProcessBuilder("bash", scriptPath.toAbsolutePath().toString());
        pb.redirectErrorStream(true);
        Map<String, String> env = pb.environment();
        env.put("NAS_RUNNER_PROTOCOL", "1");
        env.put("NAS_SMB_HOST", (nasHost == null || nasHost.isBlank()) ? "nas.localdomain" : nasHost.trim());
        env.put("SMB_USER", profile.sambaUser());
        env.put("NAS_SAMBA_USER", profile.sambaUser());
        env.put("NAS_LOCAL_SYMLINK_ROOT", defaultLocalNasMountRoot().toString());

        Process proc = pb.start();
        try (OutputStream stdin = proc.getOutputStream()) {
            if (smbPassword != null && !smbPassword.isEmpty()) {
                stdin.write((smbPassword + "\n").getBytes(StandardCharsets.UTF_8));
                stdin.flush();
            }
        }

        AnsiStreamSanitizer sanitizer = new AnsiStreamSanitizer();
        StringBuilder fullLog = new StringBuilder();
        byte[] buf = new byte[2048];
        InputStream stdout = proc.getInputStream();

        while (true) {
            if (cancelled != null && cancelled.getAsBoolean()) {
                proc.destroyForcibly();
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

            while (stdout.available() > 0) {
                int n = stdout.read(buf);
                if (n <= 0) break;
                appendRedacted(sanitizer.acceptBytes(buf, 0, n), smbPassword, fullLog, onLiveOutput);
            }

            if (!proc.isAlive()) {
                int n;
                while ((n = stdout.read(buf)) > 0) {
                    appendRedacted(sanitizer.acceptBytes(buf, 0, n), smbPassword, fullLog, onLiveOutput);
                }
                break;
            }

            try {
                Thread.sleep(35);
            } catch (InterruptedException ie) {
                proc.destroyForcibly();
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted running local script " + script.fileName(), ie);
            }
        }

        int rawExit = proc.exitValue();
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
    }

    private static void appendRedacted(
            String chunk,
            String secret,
            StringBuilder fullLog,
            Consumer<String> onLiveOutput
    ) {
        if (chunk == null || chunk.isEmpty()) {
            return;
        }
        String safe = (secret != null && !secret.isEmpty()) ? chunk.replace(secret, "********") : chunk;
        fullLog.append(safe);
        if (onLiveOutput != null) {
            onLiveOutput.accept(safe);
        }
    }

    private static Path resolveCurrentUserGvfsDir() {
        String xdgRuntime = System.getenv("XDG_RUNTIME_DIR");
        if (xdgRuntime != null && !xdgRuntime.isBlank()) {
            return Path.of(xdgRuntime, "gvfs");
        }
        try {
            Process p = new ProcessBuilder("id", "-u").start();
            if (p.waitFor(2, TimeUnit.SECONDS)) {
                String uid = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
                if (!uid.isEmpty()) {
                    return Path.of("/run/user", uid, "gvfs");
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static String extractGvfsParam(String dirName, String prefix) {
        int idx = dirName.indexOf(prefix);
        if (idx < 0) return "";
        int start = idx + prefix.length();
        int comma = dirName.indexOf(',', start);
        return comma >= 0 ? dirName.substring(start, comma) : dirName.substring(start);
    }
}

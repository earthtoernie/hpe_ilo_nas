package com.earthtoernie.nas.runner.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Persists host-specific Script Runner profile & drive environment settings in
 * {@code ~/.config/hpe-ilo-nas/script-runner.properties}, completely separate from {@code iloCore}.
 */
public class RunnerProfileStore {
    private static final Logger log = LoggerFactory.getLogger(RunnerProfileStore.class);

    private final Path file;

    public RunnerProfileStore() {
        this(defaultPath());
    }

    public RunnerProfileStore(Path file) {
        this.file = file;
    }

    public static Path defaultPath() {
        String xdg = System.getenv("XDG_CONFIG_HOME");
        Path base = (xdg != null && !xdg.isBlank())
                ? Path.of(xdg)
                : Path.of(System.getProperty("user.home"), ".config");
        return base.resolve("hpe-ilo-nas").resolve("script-runner.properties");
    }

    public Path getFile() {
        return file;
    }

    public RunnerProfileConfig load() {
        RunnerProfileConfig d = RunnerProfileConfig.defaults();
        if (!Files.exists(file)) {
            return d;
        }
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            p.load(in);
        } catch (IOException e) {
            log.warn("Could not read {}; falling back to defaults: {}", file, e.getMessage());
            return d;
        }
        return new RunnerProfileConfig(
                p.getProperty("runner.backendId", d.backendId()),
                p.getProperty("runner.remoteScriptDir", d.remoteScriptDir()),
                p.getProperty("env.NAS_DATA_DRIVE", d.dataDriveDevice()),
                p.getProperty("env.NAS_DATA_MAPPER", d.dataDriveMapper()),
                p.getProperty("env.NAS_DATA_MOUNT", d.dataDriveMount()),
                p.getProperty("env.NAS_BACKUP_DRIVE", d.backupDriveDevice()),
                p.getProperty("env.NAS_BACKUP_MAPPER", d.backupDriveMapper()),
                p.getProperty("env.NAS_BACKUP_MOUNT", d.backupDriveMount()),
                p.getProperty("env.NAS_SAMBA_USER", d.sambaUser())
        );
    }

    public void save(RunnerProfileConfig cfg) throws IOException {
        Path parent = file.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Properties p = new Properties();
        p.setProperty("runner.backendId", cfg.backendId());
        p.setProperty("runner.remoteScriptDir", cfg.remoteScriptDir());
        p.setProperty("env.NAS_DATA_DRIVE", cfg.dataDriveDevice());
        p.setProperty("env.NAS_DATA_MAPPER", cfg.dataDriveMapper());
        p.setProperty("env.NAS_DATA_MOUNT", cfg.dataDriveMount());
        p.setProperty("env.NAS_BACKUP_DRIVE", cfg.backupDriveDevice());
        p.setProperty("env.NAS_BACKUP_MAPPER", cfg.backupDriveMapper());
        p.setProperty("env.NAS_BACKUP_MOUNT", cfg.backupDriveMount());
        p.setProperty("env.NAS_SAMBA_USER", cfg.sambaUser());
        try (OutputStream out = Files.newOutputStream(file)) {
            p.store(out, "NAS Custom Script Runner Profile & Universal Drive Environment Variables");
        }
    }
}

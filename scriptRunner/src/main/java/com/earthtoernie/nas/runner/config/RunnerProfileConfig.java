package com.earthtoernie.nas.runner.config;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Universal drive & remote script directory profile injected as environment variables into
 * {@code @NAS-SCRIPT-META} scripts (and persisted to {@code ~/.config/nas-scripts/drives.env}).
 */
public record RunnerProfileConfig(
        String backendId,
        String remoteScriptDir,
        String dataDriveDevice,
        String dataDriveMapper,
        String dataDriveMount,
        String backupDriveDevice,
        String backupDriveMapper,
        String backupDriveMount,
        String sambaUser
) {
    public static final String DEFAULT_BACKEND_ID = "ubuntu-luks-rsync";
    public static final String DEFAULT_SCRIPT_DIR = "/home/administrator/scripts";
    public static final String DEFAULT_DATA_DRIVE = "/dev/disk/by-id/ata-Samsung_SSD_870_EVO_4TB_<PRIMARY_SSD_SERIAL>";
    public static final String DEFAULT_DATA_MAPPER = "nasdrive";
    public static final String DEFAULT_DATA_MOUNT = "/mnt/nasdrive";
    public static final String DEFAULT_BACKUP_DRIVE = "/dev/disk/by-id/ata-Samsung_SSD_870_EVO_4TB_<BACKUP_SSD_SERIAL>";
    public static final String DEFAULT_BACKUP_MAPPER = "backupdrive";
    public static final String DEFAULT_BACKUP_MOUNT = "/mnt/backupdrive";
    public static final String DEFAULT_SAMBA_USER = "nasuser";

    public RunnerProfileConfig {
        backendId = cleanOr(backendId, DEFAULT_BACKEND_ID);
        remoteScriptDir = cleanOr(remoteScriptDir, DEFAULT_SCRIPT_DIR);
        dataDriveDevice = clean(dataDriveDevice);
        dataDriveMapper = cleanOr(dataDriveMapper, DEFAULT_DATA_MAPPER);
        dataDriveMount = cleanOr(dataDriveMount, DEFAULT_DATA_MOUNT);
        backupDriveDevice = clean(backupDriveDevice);
        backupDriveMapper = cleanOr(backupDriveMapper, DEFAULT_BACKUP_MAPPER);
        backupDriveMount = cleanOr(backupDriveMount, DEFAULT_BACKUP_MOUNT);
        sambaUser = cleanOr(sambaUser, DEFAULT_SAMBA_USER);
    }

    public static RunnerProfileConfig defaults() {
        return new RunnerProfileConfig(
                DEFAULT_BACKEND_ID,
                DEFAULT_SCRIPT_DIR,
                DEFAULT_DATA_DRIVE,
                DEFAULT_DATA_MAPPER,
                DEFAULT_DATA_MOUNT,
                DEFAULT_BACKUP_DRIVE,
                DEFAULT_BACKUP_MAPPER,
                DEFAULT_BACKUP_MOUNT,
                DEFAULT_SAMBA_USER
        );
    }

    public Map<String, String> toEnvMap() {
        Map<String, String> env = new LinkedHashMap<>();
        env.put("NAS_RUNNER_PROTOCOL", "1");
        env.put("HDD_SN1", dataDriveDevice);
        env.put("HDD_MAPPER1", dataDriveMapper);
        env.put("HDD_MOUNT1", dataDriveMount);
        env.put("NAS_DATA_DRIVE", dataDriveDevice);
        env.put("NAS_DATA_MAPPER", dataDriveMapper);
        env.put("NAS_DATA_MOUNT", dataDriveMount);
        env.put("HDD_SN2", backupDriveDevice);
        env.put("HDD_MAPPER2", backupDriveMapper);
        env.put("HDD_MOUNT2", backupDriveMount);
        env.put("NAS_BACKUP_DRIVE", backupDriveDevice);
        env.put("NAS_BACKUP_MAPPER", backupDriveMapper);
        env.put("NAS_BACKUP_MOUNT", backupDriveMount);
        env.put("SMB_USER", sambaUser);
        env.put("NAS_SAMBA_USER", sambaUser);
        return env;
    }

    public String toDrivesEnvFileContent() {
        return "# Universal NAS Drive Environment Configuration (~/.config/nas-scripts/drives.env)\n"
                + "# Managed by HPE iLO NAS Manager Script Runner\n\n"
                + "NAS_DATA_DRIVE=\"" + escapeDoubleQuotes(dataDriveDevice) + "\"\n"
                + "HDD_SN1=\"$NAS_DATA_DRIVE\"\n"
                + "NAS_DATA_MAPPER=\"" + escapeDoubleQuotes(dataDriveMapper) + "\"\n"
                + "HDD_MAPPER1=\"$NAS_DATA_MAPPER\"\n"
                + "NAS_DATA_MOUNT=\"" + escapeDoubleQuotes(dataDriveMount) + "\"\n"
                + "HDD_MOUNT1=\"$NAS_DATA_MOUNT\"\n\n"
                + "NAS_BACKUP_DRIVE=\"" + escapeDoubleQuotes(backupDriveDevice) + "\"\n"
                + "HDD_SN2=\"$NAS_BACKUP_DRIVE\"\n"
                + "NAS_BACKUP_MAPPER=\"" + escapeDoubleQuotes(backupDriveMapper) + "\"\n"
                + "HDD_MAPPER2=\"$NAS_BACKUP_MAPPER\"\n"
                + "NAS_BACKUP_MOUNT=\"" + escapeDoubleQuotes(backupDriveMount) + "\"\n"
                + "HDD_MOUNT2=\"$NAS_BACKUP_MOUNT\"\n\n"
                + "NAS_SAMBA_USER=\"" + escapeDoubleQuotes(sambaUser) + "\"\n"
                + "SMB_USER=\"$NAS_SAMBA_USER\"\n";
    }

    public static RunnerProfileConfig mergeFromDrivesEnvText(RunnerProfileConfig base, String envFileText) {
        if (envFileText == null || envFileText.isBlank()) {
            return base;
        }
        String dataDrive = base.dataDriveDevice();
        String dataMapper = base.dataDriveMapper();
        String dataMount = base.dataDriveMount();
        String backupDrive = base.backupDriveDevice();
        String backupMapper = base.backupDriveMapper();
        String backupMount = base.backupDriveMount();
        String sambaUser = base.sambaUser();

        for (String rawLine : envFileText.lines().toList()) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            if (line.startsWith("export ")) {
                line = line.substring("export ".length()).trim();
            }
            int eq = line.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = line.substring(0, eq).trim();
            String val = unquote(line.substring(eq + 1).trim());
            switch (key) {
                case "NAS_DATA_DRIVE", "HDD_SN1" -> {
                    if (!val.startsWith("$")) dataDrive = val;
                }
                case "NAS_DATA_MAPPER", "HDD_MAPPER1" -> {
                    if (!val.startsWith("$")) dataMapper = val;
                }
                case "NAS_DATA_MOUNT", "HDD_MOUNT1" -> {
                    if (!val.startsWith("$")) dataMount = val;
                }
                case "NAS_BACKUP_DRIVE", "HDD_SN2" -> {
                    if (!val.startsWith("$")) backupDrive = val;
                }
                case "NAS_BACKUP_MAPPER", "HDD_MAPPER2" -> {
                    if (!val.startsWith("$")) backupMapper = val;
                }
                case "NAS_BACKUP_MOUNT", "HDD_MOUNT2" -> {
                    if (!val.startsWith("$")) backupMount = val;
                }
                case "NAS_SAMBA_USER", "SMB_USER" -> {
                    if (!val.startsWith("$")) sambaUser = val;
                }
            }
        }
        return new RunnerProfileConfig(
                base.backendId(),
                base.remoteScriptDir(),
                dataDrive,
                dataMapper,
                dataMount,
                backupDrive,
                backupMapper,
                backupMount,
                sambaUser
        );
    }

    private static String unquote(String v) {
        if (v.length() >= 2 && ((v.startsWith("\"") && v.endsWith("\"")) || (v.startsWith("'") && v.endsWith("'")))) {
            return v.substring(1, v.length() - 1);
        }
        return v;
    }

    private static String escapeDoubleQuotes(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String clean(String s) {
        return s == null ? "" : s.trim();
    }

    private static String cleanOr(String s, String fallback) {
        String c = clean(s);
        return c.isEmpty() ? fallback : c;
    }
}

package com.earthtoernie.nas.runner.model;

import java.util.Locale;
import java.util.Optional;

/**
 * Official filename convention tokens parsed directly from script filenames, e.g.
 * {@code 20_isadmin_hddkey1_hddsn1_hddsn2_hddkey2__unlock-all-drives.sh}.
 */
public enum ConventionToken {
    ISADMIN(
            "isadmin",
            "Privilege (sudo)",
            "Elevates via 'sudo -S' as administrator (UID 1000), sending the administrator SSH password on stdin line 1."
    ),
    HDDKEY1(
            "hddkey1",
            "Drive 1 LUKS Key",
            "Pipes Primary NAS Drive (Drive 1) LUKS unlock passphrase from GNOME Keyring over non-echoed stdin."
    ),
    HDDKEY2(
            "hddkey2",
            "Drive 2 LUKS Key",
            "Pipes Backup NAS Drive (Drive 2) LUKS unlock passphrase from GNOME Keyring over non-echoed stdin."
    ),
    HDDSN1(
            "hddsn1",
            "Drive 1 Device Env",
            "Injects Primary Drive env vars: HDD_SN1 / NAS_DATA_DRIVE, HDD_MAPPER1 / NAS_DATA_MAPPER, HDD_MOUNT1 / NAS_DATA_MOUNT."
    ),
    HDDSN2(
            "hddsn2",
            "Drive 2 Device Env",
            "Injects Backup Drive env vars: HDD_SN2 / NAS_BACKUP_DRIVE, HDD_MAPPER2 / NAS_BACKUP_MAPPER, HDD_MOUNT2 / NAS_BACKUP_MOUNT."
    ),
    SMBUSER(
            "smbuser",
            "Samba Share User",
            "Injects SMB_USER / NAS_SAMBA_USER (default 'nasuser', UID 1001)."
    ),
    CONFIRM(
            "confirm",
            "UI Confirmation",
            "Prompts a confirmation dialog before running when 'Confirm Sync/Unmount' is enabled."
    ),
    LOCAL(
            "local",
            "Desktop Workstation",
            "Marks a local Ubuntu desktop client script (e.g. CIFS/SMB mount) rather than a remote NAS SSH script."
    );

    private final String token;
    private final String shortCategory;
    private final String explanation;

    ConventionToken(String token, String shortCategory, String explanation) {
        this.token = token;
        this.shortCategory = shortCategory;
        this.explanation = explanation;
    }

    public String token() {
        return token;
    }

    public String shortCategory() {
        return shortCategory;
    }

    public String explanation() {
        return explanation;
    }

    public boolean isLuksKeyToken() {
        return this == HDDKEY1 || this == HDDKEY2;
    }

    public static Optional<ConventionToken> fromSegment(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        for (ConventionToken ct : values()) {
            if (ct.token.equals(norm)) {
                return Optional.of(ct);
            }
        }
        return Optional.empty();
    }
}

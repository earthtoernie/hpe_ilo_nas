package com.earthtoernie.ilo.secrets;

public enum SecretKey {
    CONNECTION_URL(
            "connection-url",
            "iLO Connection URL",
            "1. iLO Connection & Redfish",
            "HTTPS URL or host of HPE iLO (Redfish & SSH target)",
            false
    ),
    ILO_USERNAME(
            "ilo-username",
            "iLO Username",
            "1. iLO Connection & Redfish",
            "Account name used for HPE iLO Redfish API & SSH",
            false
    ),
    ILO_PASSWORD(
            "ilo-password",
            "iLO Login / Redfish Password",
            "1. iLO Connection & Redfish",
            "Password for HPE iLO Redfish API (and shared SSH password)",
            true
    ),
    SSH_PRIVATE_KEY(
            "ssh-private-key",
            "SSH Private Key (Keyring Vault)",
            "2. iLO SSH & VSP Console",
            "OpenSSH or PEM private key stored directly in Keyring",
            true
    ),
    SSH_KEY_PASSPHRASE(
            "ssh-key-passphrase",
            "SSH Private Key Passphrase",
            "2. iLO SSH & VSP Console",
            "Optional passphrase unlocking an encrypted SSH private key",
            true
    ),
    SSH_PASSWORD(
            "ssh-password",
            "Separate iLO SSH Password",
            "2. iLO SSH & VSP Console",
            "Dedicated SSH password when not reusing iLO Login Password",
            true
    ),
    DMCRYPT_PASSPHRASE(
            "dmcrypt-passphrase",
            "Initial OS Boot LUKS Passphrase (iLO VSP)",
            "3. Pre-Boot OS LUKS (iLO VSP)",
            "Unlocks only the primary OS boot drive over iLO VSP (separate from secondary NAS data disks)",
            true
    ),
    NAS_SSH_HOST(
            "nas-ssh-host",
            "NAS OS Host / IP",
            "4. Post-Boot NAS OS SSH",
            "Hostname or IP of the booted NAS Linux OS for SSH login",
            false
    ),
    NAS_SSH_USERNAME(
            "nas-ssh-username",
            "NAS OS SSH Username",
            "4. Post-Boot NAS OS SSH",
            "Administrator username on the booted NAS Linux OS",
            false
    ),
    NAS_SSH_PASSWORD(
            "nas-ssh-password",
            "NAS OS Administrator Password",
            "4. Post-Boot NAS OS SSH",
            "SSH password for logging into the booted NAS OS administrator account",
            true
    );

    private final String id;
    private final String displayName;
    private final String category;
    private final String description;
    private final boolean sensitive;

    SecretKey(String id, String displayName, String category, String description, boolean sensitive) {
        this.id = id;
        this.displayName = displayName;
        this.category = category;
        this.description = description;
        this.sensitive = sensitive;
    }

    public String id() {
        return id;
    }

    public String displayName() {
        return displayName;
    }

    public String category() {
        return category;
    }

    public String description() {
        return description;
    }

    public boolean sensitive() {
        return sensitive;
    }

    public String labelFor(String host, String username) {
        if (SecretStore.PROFILE_SCOPE_HOST.equalsIgnoreCase(host)) {
            return "HPE iLO NAS — " + displayName;
        }
        return "HPE iLO NAS — " + displayName + " (" + username + "@" + host + ")";
    }
}

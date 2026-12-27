package com.earthtoernie.ilo.secrets;

public enum SecretKey {
    ILO_PASSWORD("ilo-password", "HPE iLO Password"),
    SSH_PASSWORD("ssh-password", "HPE iLO SSH Password"),
    SSH_KEY_PASSPHRASE("ssh-key-passphrase", "HPE iLO SSH Key Passphrase"),
    DMCRYPT_PASSPHRASE("dmcrypt-passphrase", "NAS dm_crypt Unlock Passphrase");

    private final String id;
    private final String labelPrefix;

    SecretKey(String id, String labelPrefix) {
        this.id = id;
        this.labelPrefix = labelPrefix;
    }

    public String id() {
        return id;
    }

    public String labelFor(String host, String username) {
        return labelPrefix + " (" + username + "@" + host + ")";
    }
}

package com.earthtoernie.ilo.config;

public enum SshAuthMethod {
    SSH_KEY_STORED("SSH Private Key (Stored in Keyring)"),
    SSH_KEY_FILE("SSH Private Key File (on Disk)"),
    SSH_KEY_AGENT("System SSH Agent (ssh-agent)"),
    PASSWORD("SSH Password");

    private final String displayName;

    SshAuthMethod(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }

    @Override
    public String toString() {
        return displayName;
    }
}

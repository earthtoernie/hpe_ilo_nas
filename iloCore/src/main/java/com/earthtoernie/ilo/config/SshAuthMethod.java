package com.earthtoernie.ilo.config;

public enum SshAuthMethod {
    SSH_KEY_AGENT("SSH Key (ssh-agent / Ubuntu Keyring)"),
    SSH_KEY_FILE("SSH Private Key File"),
    PASSWORD("Password");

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

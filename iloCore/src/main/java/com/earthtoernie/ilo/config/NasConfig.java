package com.earthtoernie.ilo.config;

public record NasConfig(
        String iloHost,
        String iloUsername,
        int sshPort,
        boolean trustSelfSignedTls,
        SshAuthMethod sshAuthMethod,
        String sshPrivateKeyPath,
        boolean useSharedIloPasswordForSsh,
        String unlockPromptPattern,
        String loginReadyPattern,
        boolean autoRefreshEnabled,
        int autoRefreshIntervalSeconds,
        boolean rememberIloPassword,
        boolean rememberDmCryptPassphrase
) {
    public static NasConfig defaults() {
        return new NasConfig(
                "ilo.localdomain",
                "Administrator",
                22,
                true,
                SshAuthMethod.SSH_KEY_AGENT,
                System.getProperty("user.home") + "/.ssh/id_ed25519",
                true,
                "unlock disk dm_crypt-0:",
                "login:",
                false,
                15,
                true,
                false
        );
    }
}

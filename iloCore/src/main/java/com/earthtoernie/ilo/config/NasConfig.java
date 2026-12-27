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
        String nasOsHost,
        String nasOsUsername,
        int nasOsSshPort,
        SshAuthMethod nasOsSshAuthMethod,
        String nasOsPrivateKeyPath,
        boolean useIloPasswordForNasSsh,
        boolean autoRefreshEnabled,
        int autoRefreshIntervalSeconds,
        boolean rememberIloCredentials,
        boolean rememberSshCredentials,
        boolean rememberDmCryptPassphrase,
        boolean rememberNasSshCredentials
) {
    public static final String DEFAULT_UNLOCK_PROMPT = "Please enter passphrase for disk";
    public static final String DEFAULT_LOGIN_PROMPT = "login:";

    public NasConfig(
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
            boolean rememberIloCredentials,
            boolean rememberSshCredentials,
            boolean rememberDmCryptPassphrase
    ) {
        this(
                iloHost,
                iloUsername,
                sshPort,
                trustSelfSignedTls,
                sshAuthMethod,
                sshPrivateKeyPath,
                useSharedIloPasswordForSsh,
                unlockPromptPattern,
                loginReadyPattern,
                "nas.localdomain",
                "administrator",
                22,
                SshAuthMethod.PASSWORD,
                sshPrivateKeyPath,
                false,
                autoRefreshEnabled,
                autoRefreshIntervalSeconds,
                rememberIloCredentials,
                rememberSshCredentials,
                rememberDmCryptPassphrase,
                true
        );
    }

    public static NasConfig defaults() {
        String defaultKeyPath = System.getProperty("user.home") + "/.ssh/id_ed25519";
        return new NasConfig(
                "https://ilo.localdomain",
                "Administrator",
                22,
                true,
                SshAuthMethod.SSH_KEY_AGENT,
                defaultKeyPath,
                true,
                "",
                "",
                "nas.localdomain",
                "administrator",
                22,
                SshAuthMethod.PASSWORD,
                defaultKeyPath,
                false,
                false,
                15,
                true,
                true,
                true,
                true
        );
    }

    public String effectiveUnlockPromptPattern() {
        return (unlockPromptPattern == null || unlockPromptPattern.isBlank())
                ? DEFAULT_UNLOCK_PROMPT
                : unlockPromptPattern;
    }

    public String effectiveLoginReadyPattern() {
        return (loginReadyPattern == null || loginReadyPattern.isBlank())
                ? DEFAULT_LOGIN_PROMPT
                : loginReadyPattern;
    }

    public IloTarget target() {
        return IloTarget.parse(iloHost);
    }

    public NasConfig withTargets(String connectionUrl, String iloUser, String nasHost, String nasUser) {
        return new NasConfig(
                connectionUrl == null ? "" : connectionUrl.trim(),
                iloUser == null ? "" : iloUser.trim(),
                sshPort,
                trustSelfSignedTls,
                sshAuthMethod,
                sshPrivateKeyPath,
                useSharedIloPasswordForSsh,
                unlockPromptPattern,
                loginReadyPattern,
                nasHost == null ? "" : nasHost.trim(),
                (nasUser == null || nasUser.isBlank()) ? "administrator" : nasUser.trim(),
                nasOsSshPort,
                nasOsSshAuthMethod,
                nasOsPrivateKeyPath,
                useIloPasswordForNasSsh,
                autoRefreshEnabled,
                autoRefreshIntervalSeconds,
                rememberIloCredentials,
                rememberSshCredentials,
                rememberDmCryptPassphrase,
                rememberNasSshCredentials
        );
    }

    public NasConfig withConnectionTarget(String connectionUrl, String username) {
        return withTargets(connectionUrl, username, nasOsHost, nasOsUsername);
    }

    public NasConfig withAutoRefreshEnabled(boolean enabled) {
        return new NasConfig(
                iloHost,
                iloUsername,
                sshPort,
                trustSelfSignedTls,
                sshAuthMethod,
                sshPrivateKeyPath,
                useSharedIloPasswordForSsh,
                unlockPromptPattern,
                loginReadyPattern,
                nasOsHost,
                nasOsUsername,
                nasOsSshPort,
                nasOsSshAuthMethod,
                nasOsPrivateKeyPath,
                useIloPasswordForNasSsh,
                enabled,
                autoRefreshIntervalSeconds,
                rememberIloCredentials,
                rememberSshCredentials,
                rememberDmCryptPassphrase,
                rememberNasSshCredentials
        );
    }
}

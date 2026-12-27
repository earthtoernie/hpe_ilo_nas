package com.earthtoernie.ilo.secrets;

import com.earthtoernie.ilo.config.IloTarget;
import com.earthtoernie.ilo.config.NasConfig;

/**
 * Unified runtime bundle of connection credentials and secrets used across
 * Redfish HTTPS, iLO SSH VSP, pre-boot {@code dm_crypt} disk unlock, and
 * post-boot NAS OS SSH login.
 */
public record NasCredentials(
        String connectionUrl,
        String iloUsername,
        String iloPassword,
        String sshPrivateKey,
        String sshKeyPassphrase,
        String separateSshPassword,
        String dmCryptPassphrase,
        String nasOsHost,
        String nasOsUsername,
        String nasOsPassword
) {
    public NasCredentials {
        connectionUrl = clean(connectionUrl);
        iloUsername = clean(iloUsername);
        iloPassword = nonNull(iloPassword);
        sshPrivateKey = nonNull(sshPrivateKey);
        sshKeyPassphrase = nonNull(sshKeyPassphrase);
        separateSshPassword = nonNull(separateSshPassword);
        dmCryptPassphrase = nonNull(dmCryptPassphrase);
        nasOsHost = clean(nasOsHost);
        nasOsUsername = clean(nasOsUsername);
        nasOsPassword = nonNull(nasOsPassword);
    }

    public NasCredentials(
            String connectionUrl,
            String iloUsername,
            String iloPassword,
            String sshPrivateKey,
            String sshKeyPassphrase,
            String separateSshPassword,
            String dmCryptPassphrase
    ) {
        this(
                connectionUrl,
                iloUsername,
                iloPassword,
                sshPrivateKey,
                sshKeyPassphrase,
                separateSshPassword,
                dmCryptPassphrase,
                "",
                "administrator",
                ""
        );
    }

    public static NasCredentials empty() {
        return new NasCredentials("", "", "", "", "", "", "", "", "administrator", "");
    }

    public IloTarget target() {
        return IloTarget.parse(connectionUrl);
    }

    public boolean hasConnectionTarget() {
        return !target().isEmpty() && !iloUsername.isBlank();
    }

    public boolean hasIloPassword() {
        return !iloPassword.isEmpty();
    }

    public boolean hasStoredSshPrivateKey() {
        return !sshPrivateKey.isBlank();
    }

    public boolean hasDmCryptPassphrase() {
        return !dmCryptPassphrase.isEmpty();
    }

    public String effectiveSshPassword(boolean useSharedIloPassword) {
        if (useSharedIloPassword || separateSshPassword.isEmpty()) {
            return iloPassword;
        }
        return separateSshPassword;
    }

    public String effectiveNasHost(NasConfig config, String fallbackRedfishHostName) {
        String candidate = !nasOsHost.isBlank()
                ? nasOsHost
                : (config != null && !config.nasOsHost().isBlank() ? config.nasOsHost() : fallbackRedfishHostName);
        if (candidate == null || candidate.isBlank()) {
            return "";
        }
        return IloTarget.parse(candidate).sshHost();
    }

    public String effectiveNasUsername(NasConfig config) {
        if (!nasOsUsername.isBlank()) {
            return nasOsUsername;
        }
        if (config != null && !config.nasOsUsername().isBlank()) {
            return config.nasOsUsername();
        }
        return "administrator";
    }

    public String effectiveNasPassword(boolean useIloPasswordForNasSsh) {
        if (useIloPasswordForNasSsh || nasOsPassword.isEmpty()) {
            return iloPassword;
        }
        return nasOsPassword;
    }

    public boolean isSshConfigured(NasConfig config) {
        if (!hasConnectionTarget()) {
            return false;
        }
        return switch (config.sshAuthMethod()) {
            case SSH_KEY_STORED -> hasStoredSshPrivateKey();
            case SSH_KEY_FILE -> config.sshPrivateKeyPath() != null && !config.sshPrivateKeyPath().isBlank();
            case SSH_KEY_AGENT -> true;
            case PASSWORD -> !effectiveSshPassword(config.useSharedIloPasswordForSsh()).isEmpty();
        };
    }

    public boolean isNasSshConfigured(NasConfig config, String fallbackRedfishHostName) {
        if (effectiveNasHost(config, fallbackRedfishHostName).isBlank()) {
            return false;
        }
        if (effectiveNasUsername(config).isBlank()) {
            return false;
        }
        return switch (config.nasOsSshAuthMethod()) {
            case SSH_KEY_STORED -> hasStoredSshPrivateKey();
            case SSH_KEY_FILE -> (config.nasOsPrivateKeyPath() != null && !config.nasOsPrivateKeyPath().isBlank())
                    || (config.sshPrivateKeyPath() != null && !config.sshPrivateKeyPath().isBlank());
            case SSH_KEY_AGENT -> true;
            case PASSWORD -> !effectiveNasPassword(config.useIloPasswordForNasSsh()).isEmpty();
        };
    }

    public NasCredentials withDmCryptPassphrase(String passphrase) {
        return new NasCredentials(
                connectionUrl,
                iloUsername,
                iloPassword,
                sshPrivateKey,
                sshKeyPassphrase,
                separateSshPassword,
                passphrase,
                nasOsHost,
                nasOsUsername,
                nasOsPassword
        );
    }

    public String valueFor(SecretKey key) {
        return switch (key) {
            case CONNECTION_URL -> connectionUrl;
            case ILO_USERNAME -> iloUsername;
            case ILO_PASSWORD -> iloPassword;
            case SSH_PRIVATE_KEY -> sshPrivateKey;
            case SSH_KEY_PASSPHRASE -> sshKeyPassphrase;
            case SSH_PASSWORD -> separateSshPassword;
            case DMCRYPT_PASSPHRASE -> dmCryptPassphrase;
            case NAS_SSH_HOST -> nasOsHost;
            case NAS_SSH_USERNAME -> nasOsUsername;
            case NAS_SSH_PASSWORD -> nasOsPassword;
        };
    }

    private static String clean(String s) {
        return s == null ? "" : s.trim();
    }

    private static String nonNull(String s) {
        return s == null ? "" : s;
    }
}

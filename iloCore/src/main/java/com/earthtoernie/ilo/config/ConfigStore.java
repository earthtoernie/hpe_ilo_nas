package com.earthtoernie.ilo.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Loads and persists non-secret NAS manager settings in ~/.config/hpe-ilo-nas/config.properties.
 * Secrets and connection credentials belong in {@link com.earthtoernie.ilo.secrets.SecretStore}.
 */
public class ConfigStore {
    private static final Logger log = LoggerFactory.getLogger(ConfigStore.class);

    private final Path configFile;

    public ConfigStore() {
        this(defaultConfigPath());
    }

    public ConfigStore(Path configFile) {
        this.configFile = configFile;
    }

    public static Path defaultConfigPath() {
        String xdgConfig = System.getenv("XDG_CONFIG_HOME");
        Path base = (xdgConfig != null && !xdgConfig.isBlank())
                ? Path.of(xdgConfig)
                : Path.of(System.getProperty("user.home"), ".config");
        return base.resolve("hpe-ilo-nas").resolve("config.properties");
    }

    public Path getConfigFile() {
        return configFile;
    }

    public NasConfig load() {
        NasConfig defaults = NasConfig.defaults();
        if (!Files.exists(configFile)) {
            return defaults;
        }
        Properties props = new Properties();
        try (InputStream in = Files.newInputStream(configFile)) {
            props.load(in);
        } catch (IOException e) {
            log.warn("Could not read config from {}; falling back to defaults: {}", configFile, e.getMessage());
            return defaults;
        }

        String rememberIloProp = props.getProperty("keyring.rememberIloCredentials",
                props.getProperty("keyring.rememberIloPassword"));
        String iloKeyPath = props.getProperty("ssh.privateKeyPath", defaults.sshPrivateKeyPath()).trim();

        String rawNasHost = props.getProperty("nas.host", defaults.nasOsHost()).trim();
        String effectiveNasHost = rawNasHost.isEmpty() ? defaults.nasOsHost() : rawNasHost;

        return new NasConfig(
                props.getProperty("ilo.host", defaults.iloHost()).trim(),
                props.getProperty("ilo.username", defaults.iloUsername()).trim(),
                parseInt(props.getProperty("ssh.port"), defaults.sshPort()),
                parseBool(props.getProperty("tls.trustSelfSigned"), defaults.trustSelfSignedTls()),
                parseAuthMethod(props.getProperty("ssh.authMethod"), defaults.sshAuthMethod()),
                iloKeyPath,
                parseBool(props.getProperty("ssh.useSharedIloPassword"), defaults.useSharedIloPasswordForSsh()),
                normalizeUnlockPrompt(props.getProperty("vsp.unlockPrompt", defaults.unlockPromptPattern())),
                normalizeLoginPrompt(props.getProperty("vsp.loginReady", defaults.loginReadyPattern())),
                effectiveNasHost,
                props.getProperty("nas.username", defaults.nasOsUsername()).trim(),
                parseInt(props.getProperty("nas.sshPort"), defaults.nasOsSshPort()),
                parseAuthMethod(props.getProperty("nas.sshAuthMethod"), defaults.nasOsSshAuthMethod()),
                props.getProperty("nas.privateKeyPath", iloKeyPath).trim(),
                parseBool(props.getProperty("nas.useIloPassword"), defaults.useIloPasswordForNasSsh()),
                parseBool(props.getProperty("ui.autoRefresh"), defaults.autoRefreshEnabled()),
                Math.max(5, parseInt(props.getProperty("ui.autoRefreshSeconds"), defaults.autoRefreshIntervalSeconds())),
                parseBool(rememberIloProp, defaults.rememberIloCredentials()),
                parseBool(props.getProperty("keyring.rememberSshCredentials"), defaults.rememberSshCredentials()),
                parseBool(props.getProperty("keyring.rememberDmCryptPassphrase"), defaults.rememberDmCryptPassphrase()),
                parseBool(props.getProperty("keyring.rememberNasSshCredentials"), defaults.rememberNasSshCredentials())
        );
    }

    public void save(NasConfig config) throws IOException {
        Path parent = configFile.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Properties props = new Properties();
        props.setProperty("ilo.host", nonNull(config.iloHost()));
        props.setProperty("ilo.username", nonNull(config.iloUsername()));
        props.setProperty("ssh.port", Integer.toString(config.sshPort()));
        props.setProperty("tls.trustSelfSigned", Boolean.toString(config.trustSelfSignedTls()));
        props.setProperty("ssh.authMethod", config.sshAuthMethod().name());
        props.setProperty("ssh.privateKeyPath", nonNull(config.sshPrivateKeyPath()));
        props.setProperty("ssh.useSharedIloPassword", Boolean.toString(config.useSharedIloPasswordForSsh()));
        props.setProperty("vsp.unlockPrompt", nonNull(config.unlockPromptPattern()));
        props.setProperty("vsp.loginReady", nonNull(config.loginReadyPattern()));
        props.setProperty("nas.host", nonNull(config.nasOsHost()));
        props.setProperty("nas.username", nonNull(config.nasOsUsername()));
        props.setProperty("nas.sshPort", Integer.toString(config.nasOsSshPort()));
        props.setProperty("nas.sshAuthMethod", config.nasOsSshAuthMethod().name());
        props.setProperty("nas.privateKeyPath", nonNull(config.nasOsPrivateKeyPath()));
        props.setProperty("nas.useIloPassword", Boolean.toString(config.useIloPasswordForNasSsh()));
        props.setProperty("ui.autoRefresh", Boolean.toString(config.autoRefreshEnabled()));
        props.setProperty("ui.autoRefreshSeconds", Integer.toString(config.autoRefreshIntervalSeconds()));
        props.setProperty("keyring.rememberIloCredentials", Boolean.toString(config.rememberIloCredentials()));
        props.setProperty("keyring.rememberSshCredentials", Boolean.toString(config.rememberSshCredentials()));
        props.setProperty("keyring.rememberDmCryptPassphrase", Boolean.toString(config.rememberDmCryptPassphrase()));
        props.setProperty("keyring.rememberNasSshCredentials", Boolean.toString(config.rememberNasSshCredentials()));

        try (OutputStream out = Files.newOutputStream(configFile)) {
            props.store(out, "HPE iLO NAS Manager Configuration (credentials & secrets stored in Ubuntu Keyring)");
        }
    }

    private static String nonNull(String value) {
        return value == null ? "" : value;
    }

    private static String normalizeUnlockPrompt(String value) {
        if (value == null) {
            return "";
        }
        String trimmed = value.trim();
        // Migrate obsolete legacy initramfs-tools default to empty so UI displays the modern grey default
        if ("unlock disk dm_crypt-0:".equals(trimmed)) {
            return "";
        }
        return value;
    }

    private static String normalizeLoginPrompt(String value) {
        if (value == null) {
            return "";
        }
        if (NasConfig.DEFAULT_LOGIN_PROMPT.equals(value.trim())) {
            return "";
        }
        return value;
    }

    private static int parseInt(String value, int fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static boolean parseBool(String value, boolean fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        return Boolean.parseBoolean(value.trim());
    }

    private static SshAuthMethod parseAuthMethod(String value, SshAuthMethod fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return SshAuthMethod.valueOf(value.trim());
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }
}

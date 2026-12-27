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
 * Secrets are never written here; they belong in {@link com.earthtoernie.ilo.secrets.SecretStore}.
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

        return new NasConfig(
                props.getProperty("ilo.host", defaults.iloHost()).trim(),
                props.getProperty("ilo.username", defaults.iloUsername()).trim(),
                parseInt(props.getProperty("ssh.port"), defaults.sshPort()),
                parseBool(props.getProperty("tls.trustSelfSigned"), defaults.trustSelfSignedTls()),
                parseAuthMethod(props.getProperty("ssh.authMethod"), defaults.sshAuthMethod()),
                props.getProperty("ssh.privateKeyPath", defaults.sshPrivateKeyPath()).trim(),
                parseBool(props.getProperty("ssh.useSharedIloPassword"), defaults.useSharedIloPasswordForSsh()),
                props.getProperty("vsp.unlockPrompt", defaults.unlockPromptPattern()),
                props.getProperty("vsp.loginReady", defaults.loginReadyPattern()),
                parseBool(props.getProperty("ui.autoRefresh"), defaults.autoRefreshEnabled()),
                Math.max(5, parseInt(props.getProperty("ui.autoRefreshSeconds"), defaults.autoRefreshIntervalSeconds())),
                parseBool(props.getProperty("keyring.rememberIloPassword"), defaults.rememberIloPassword()),
                parseBool(props.getProperty("keyring.rememberDmCryptPassphrase"), defaults.rememberDmCryptPassphrase())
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
        props.setProperty("ui.autoRefresh", Boolean.toString(config.autoRefreshEnabled()));
        props.setProperty("ui.autoRefreshSeconds", Integer.toString(config.autoRefreshIntervalSeconds()));
        props.setProperty("keyring.rememberIloPassword", Boolean.toString(config.rememberIloPassword()));
        props.setProperty("keyring.rememberDmCryptPassphrase", Boolean.toString(config.rememberDmCryptPassphrase()));

        try (OutputStream out = Files.newOutputStream(configFile)) {
            props.store(out, "HPE iLO NAS Manager Configuration (secrets stored in Ubuntu Keyring)");
        }
    }

    private static String nonNull(String value) {
        return value == null ? "" : value;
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

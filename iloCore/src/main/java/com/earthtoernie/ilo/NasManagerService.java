package com.earthtoernie.ilo;

import com.earthtoernie.ilo.config.ConfigStore;
import com.earthtoernie.ilo.config.IloTarget;
import com.earthtoernie.ilo.config.NasConfig;
import com.earthtoernie.ilo.config.SshAuthMethod;
import com.earthtoernie.ilo.model.NasStatus;
import com.earthtoernie.ilo.model.PowerAction;
import com.earthtoernie.ilo.model.UnlockState;
import com.earthtoernie.ilo.redfish.RedfishClient;
import com.earthtoernie.ilo.redfish.RedfishException;
import com.earthtoernie.ilo.redfish.RedfishParser;
import com.earthtoernie.ilo.secrets.NasCredentials;
import com.earthtoernie.ilo.secrets.SecretKey;
import com.earthtoernie.ilo.secrets.SecretStore;
import com.earthtoernie.ilo.secrets.SecretStoreFactory;
import com.earthtoernie.ilo.secrets.StoredSecretStatus;
import com.earthtoernie.ilo.ssh.NasSshSession;
import com.earthtoernie.ilo.ssh.SshConnectionConfig;
import com.earthtoernie.ilo.ssh.VspListener;
import com.earthtoernie.ilo.ssh.VspSession;

import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Main backend facade coordinating Redfish status/power control, iLO SSH VSP unlock,
 * post-boot NAS OS SSH terminal login, configuration persistence, and Ubuntu GNOME Keyring secrets.
 */
public class NasManagerService implements AutoCloseable {

    private final ConfigStore configStore;
    private final SecretStore secretStore;
    private final VspSession vspSession;
    private final NasSshSession nasSshSession;

    public NasManagerService() {
        this(new ConfigStore(), SecretStoreFactory.createDefault(), new VspSession(), new NasSshSession());
    }

    public NasManagerService(ConfigStore configStore, SecretStore secretStore, VspSession vspSession) {
        this(configStore, secretStore, vspSession, new NasSshSession());
    }

    public NasManagerService(
            ConfigStore configStore,
            SecretStore secretStore,
            VspSession vspSession,
            NasSshSession nasSshSession
    ) {
        this.configStore = configStore;
        this.secretStore = secretStore;
        this.vspSession = vspSession;
        this.nasSshSession = nasSshSession;
    }

    public ConfigStore getConfigStore() {
        return configStore;
    }

    public SecretStore getSecretStore() {
        return secretStore;
    }

    public NasSshSession getNasSshSession() {
        return nasSshSession;
    }

    public record LoadedProfileState(
            NasConfig config,
            NasCredentials credentials,
            List<StoredSecretStatus> statuses
    ) {}

    /**
     * Single-pass startup loader that queries each Keyring slot at most once instead of repeating
     * D-Bus {@code libsecret} lookups across {@link #loadConfig()}, {@link #loadCredentials(NasConfig)},
     * and {@link #inspectStoredSecrets(NasConfig)}.
     */
    public LoadedProfileState loadProfileState() {
        NasConfig rawCfg = configStore.load();
        String legacyHost = IloTarget.parse(rawCfg.iloHost()).sshHost();
        String rawLegacyHost = rawCfg.iloHost();
        String legacyUser = rawCfg.iloUsername();

        Map<SecretKey, Optional<String>> fetched = new EnumMap<>(SecretKey.class);
        List<StoredSecretStatus> statuses = new ArrayList<>();
        for (SecretKey key : SecretKey.values()) {
            Optional<String> val = lookupWithFallback(key, legacyHost, rawLegacyHost, legacyUser);
            fetched.put(key, val);
            statuses.add(StoredSecretStatus.fromStoredValue(key, val.orElse(null)));
        }

        String connectionUrl = fetched.get(SecretKey.CONNECTION_URL)
                .filter(s -> !s.isBlank())
                .orElse(rawCfg.iloHost());
        String username = fetched.get(SecretKey.ILO_USERNAME)
                .filter(s -> !s.isBlank())
                .orElse(rawCfg.iloUsername());
        String iloPassword = fetched.get(SecretKey.ILO_PASSWORD).orElse("");
        String sshPrivateKey = fetched.get(SecretKey.SSH_PRIVATE_KEY).orElse("");
        String sshKeyPassphrase = fetched.get(SecretKey.SSH_KEY_PASSPHRASE).orElse("");
        String separateSshPassword = fetched.get(SecretKey.SSH_PASSWORD).orElse("");
        String dmCryptPassphrase = fetched.get(SecretKey.DMCRYPT_PASSPHRASE).orElse("");
        String nasHost = fetched.get(SecretKey.NAS_SSH_HOST)
                .filter(s -> !s.isBlank())
                .orElse(rawCfg.nasOsHost());
        String nasUser = fetched.get(SecretKey.NAS_SSH_USERNAME)
                .filter(s -> !s.isBlank())
                .orElse(rawCfg.nasOsUsername());
        String nasPassword = fetched.get(SecretKey.NAS_SSH_PASSWORD).orElse("");

        NasConfig syncedConfig = rawCfg.withTargets(connectionUrl, username, nasHost, nasUser);
        NasCredentials creds = new NasCredentials(
                connectionUrl,
                username,
                iloPassword,
                sshPrivateKey,
                sshKeyPassphrase,
                separateSshPassword,
                dmCryptPassphrase,
                nasHost,
                nasUser,
                nasPassword
        );
        return new LoadedProfileState(syncedConfig, creds, List.copyOf(statuses));
    }

    public NasConfig loadConfig() {
        NasConfig cfg = configStore.load();
        String url = secretStore.lookupProfile(SecretKey.CONNECTION_URL)
                .filter(s -> !s.isBlank())
                .orElse(cfg.iloHost());
        String user = secretStore.lookupProfile(SecretKey.ILO_USERNAME)
                .filter(s -> !s.isBlank())
                .orElse(cfg.iloUsername());
        String nasHost = secretStore.lookupProfile(SecretKey.NAS_SSH_HOST)
                .filter(s -> !s.isBlank())
                .orElse(cfg.nasOsHost());
        String nasUser = secretStore.lookupProfile(SecretKey.NAS_SSH_USERNAME)
                .filter(s -> !s.isBlank())
                .orElse(cfg.nasOsUsername());
        return cfg.withTargets(url, user, nasHost, nasUser);
    }

    public void saveConfig(NasConfig config) throws IOException {
        configStore.save(config);
    }

    public NasCredentials loadCredentials(NasConfig config) {
        String legacyHost = IloTarget.parse(config.iloHost()).sshHost();
        String rawLegacyHost = config.iloHost();
        String legacyUser = config.iloUsername();

        String connectionUrl = lookupWithFallback(SecretKey.CONNECTION_URL, legacyHost, rawLegacyHost, legacyUser)
                .filter(s -> !s.isBlank())
                .orElse(config.iloHost());
        String username = lookupWithFallback(SecretKey.ILO_USERNAME, legacyHost, rawLegacyHost, legacyUser)
                .filter(s -> !s.isBlank())
                .orElse(config.iloUsername());
        String iloPassword = lookupWithFallback(SecretKey.ILO_PASSWORD, legacyHost, rawLegacyHost, legacyUser)
                .orElse("");
        String sshPrivateKey = lookupWithFallback(SecretKey.SSH_PRIVATE_KEY, legacyHost, rawLegacyHost, legacyUser)
                .orElse("");
        String sshKeyPassphrase = lookupWithFallback(SecretKey.SSH_KEY_PASSPHRASE, legacyHost, rawLegacyHost, legacyUser)
                .orElse("");
        String separateSshPassword = lookupWithFallback(SecretKey.SSH_PASSWORD, legacyHost, rawLegacyHost, legacyUser)
                .orElse("");
        String dmCryptPassphrase = lookupWithFallback(SecretKey.DMCRYPT_PASSPHRASE, legacyHost, rawLegacyHost, legacyUser)
                .orElse("");
        String nasHost = secretStore.lookupProfile(SecretKey.NAS_SSH_HOST)
                .filter(s -> !s.isBlank())
                .orElse(config.nasOsHost());
        String nasUser = secretStore.lookupProfile(SecretKey.NAS_SSH_USERNAME)
                .filter(s -> !s.isBlank())
                .orElse(config.nasOsUsername());
        String nasPassword = secretStore.lookupProfile(SecretKey.NAS_SSH_PASSWORD)
                .orElse("");

        return new NasCredentials(
                connectionUrl,
                username,
                iloPassword,
                sshPrivateKey,
                sshKeyPassphrase,
                separateSshPassword,
                dmCryptPassphrase,
                nasHost,
                nasUser,
                nasPassword
        );
    }

    public NasConfig saveConfigAndCredentials(NasConfig config, NasCredentials credentials) throws IOException {
        String oldRawHost = config.iloHost();
        String oldSshHost = IloTarget.parse(oldRawHost).sshHost();
        String oldUser = config.iloUsername();

        NasConfig syncedConfig = config.withTargets(
                credentials.connectionUrl(),
                credentials.iloUsername(),
                credentials.nasOsHost(),
                credentials.nasOsUsername()
        );
        configStore.save(syncedConfig);

        // 1. iLO Connection & Redfish credentials
        if (syncedConfig.rememberIloCredentials()) {
            storeOrDeleteProfile(SecretKey.CONNECTION_URL, credentials.connectionUrl());
            storeOrDeleteProfile(SecretKey.ILO_USERNAME, credentials.iloUsername());
            storeOrDeleteProfile(SecretKey.ILO_PASSWORD, credentials.iloPassword());
        } else {
            secretStore.deleteProfile(SecretKey.CONNECTION_URL);
            secretStore.deleteProfile(SecretKey.ILO_USERNAME);
            secretStore.deleteProfile(SecretKey.ILO_PASSWORD);
        }
        cleanupLegacyKey(SecretKey.ILO_PASSWORD, oldSshHost, oldRawHost, oldUser);

        // 2. iLO SSH / VSP credentials
        if (syncedConfig.rememberSshCredentials()) {
            storeOrDeleteProfile(SecretKey.SSH_PRIVATE_KEY, credentials.sshPrivateKey());
            storeOrDeleteProfile(SecretKey.SSH_KEY_PASSPHRASE, credentials.sshKeyPassphrase());
            if (!syncedConfig.useSharedIloPasswordForSsh()) {
                storeOrDeleteProfile(SecretKey.SSH_PASSWORD, credentials.separateSshPassword());
            } else {
                secretStore.deleteProfile(SecretKey.SSH_PASSWORD);
            }
        } else {
            secretStore.deleteProfile(SecretKey.SSH_PRIVATE_KEY);
            secretStore.deleteProfile(SecretKey.SSH_KEY_PASSPHRASE);
            secretStore.deleteProfile(SecretKey.SSH_PASSWORD);
        }
        cleanupLegacyKey(SecretKey.SSH_KEY_PASSPHRASE, oldSshHost, oldRawHost, oldUser);
        cleanupLegacyKey(SecretKey.SSH_PASSWORD, oldSshHost, oldRawHost, oldUser);

        // 3. NAS Disk Unlock (dm_crypt) passphrase
        if (syncedConfig.rememberDmCryptPassphrase()) {
            storeOrDeleteProfile(SecretKey.DMCRYPT_PASSPHRASE, credentials.dmCryptPassphrase());
        } else {
            secretStore.deleteProfile(SecretKey.DMCRYPT_PASSPHRASE);
        }
        cleanupLegacyKey(SecretKey.DMCRYPT_PASSPHRASE, oldSshHost, oldRawHost, oldUser);

        // 4. NAS OS SSH credentials
        if (syncedConfig.rememberNasSshCredentials()) {
            storeOrDeleteProfile(SecretKey.NAS_SSH_HOST, credentials.nasOsHost());
            storeOrDeleteProfile(SecretKey.NAS_SSH_USERNAME, credentials.nasOsUsername());
            if (!syncedConfig.useIloPasswordForNasSsh()) {
                storeOrDeleteProfile(SecretKey.NAS_SSH_PASSWORD, credentials.nasOsPassword());
            } else {
                secretStore.deleteProfile(SecretKey.NAS_SSH_PASSWORD);
            }
        } else {
            secretStore.deleteProfile(SecretKey.NAS_SSH_HOST);
            secretStore.deleteProfile(SecretKey.NAS_SSH_USERNAME);
            secretStore.deleteProfile(SecretKey.NAS_SSH_PASSWORD);
        }

        return syncedConfig;
    }

    public List<StoredSecretStatus> inspectStoredSecrets(NasConfig config) {
        String legacyHost = IloTarget.parse(config.iloHost()).sshHost();
        String rawLegacyHost = config.iloHost();
        String legacyUser = config.iloUsername();

        List<StoredSecretStatus> statuses = new ArrayList<>();
        for (SecretKey key : SecretKey.values()) {
            Optional<String> val = lookupWithFallback(key, legacyHost, rawLegacyHost, legacyUser);
            statuses.add(StoredSecretStatus.fromStoredValue(key, val.orElse(null)));
        }
        return statuses;
    }

    public void deleteStoredSecret(NasConfig config, SecretKey key) {
        secretStore.deleteProfile(key);
        if (config != null) {
            String legacyHost = IloTarget.parse(config.iloHost()).sshHost();
            cleanupLegacyKey(key, legacyHost, config.iloHost(), config.iloUsername());
        }
    }

    public void clearAllStoredSecrets(NasConfig config) {
        for (SecretKey key : SecretKey.values()) {
            deleteStoredSecret(config, key);
        }
    }

    public Optional<String> lookupSecret(String host, String username, SecretKey key) {
        return secretStore.lookup(host, username, key);
    }

    public void storeSecret(String host, String username, SecretKey key, String secret) {
        secretStore.store(host, username, key, secret);
    }

    public void deleteSecret(String host, String username, SecretKey key) {
        secretStore.delete(host, username, key);
    }

    public RedfishParser.ServiceRootInfo probeIlo(String hostOrUrl, boolean trustSelfSignedTls) throws RedfishException {
        try (RedfishClient client = new RedfishClient(hostOrUrl, trustSelfSignedTls)) {
            return client.probeServiceRoot();
        }
    }

    public NasStatus fetchStatus(NasConfig config, NasCredentials credentials) throws RedfishException {
        String targetUrl = !credentials.connectionUrl().isBlank() ? credentials.connectionUrl() : config.iloHost();
        String user = !credentials.iloUsername().isBlank() ? credentials.iloUsername() : config.iloUsername();
        try (RedfishClient client = new RedfishClient(targetUrl, config.trustSelfSignedTls())) {
            client.login(user, credentials.iloPassword());
            return client.fetchStatus();
        }
    }

    public NasStatus fetchStatus(NasConfig config, String iloPassword) throws RedfishException {
        try (RedfishClient client = new RedfishClient(config.iloHost(), config.trustSelfSignedTls())) {
            client.login(config.iloUsername(), iloPassword);
            return client.fetchStatus();
        }
    }

    public void sendPowerAction(NasConfig config, NasCredentials credentials, PowerAction action) throws RedfishException {
        String targetUrl = !credentials.connectionUrl().isBlank() ? credentials.connectionUrl() : config.iloHost();
        String user = !credentials.iloUsername().isBlank() ? credentials.iloUsername() : config.iloUsername();
        try (RedfishClient client = new RedfishClient(targetUrl, config.trustSelfSignedTls())) {
            client.login(user, credentials.iloPassword());
            client.sendPowerAction(action);
        }
    }

    public void sendPowerAction(NasConfig config, String iloPassword, PowerAction action) throws RedfishException {
        try (RedfishClient client = new RedfishClient(config.iloHost(), config.trustSelfSignedTls())) {
            client.login(config.iloUsername(), iloPassword);
            client.sendPowerAction(action);
        }
    }

    public void testSshConnection(NasConfig config, NasCredentials credentials) throws IOException {
        SshConnectionConfig sshConfig = buildIloSshConfig(config, credentials);
        vspSession.testConnection(sshConfig);
    }

    public void testSshConnection(
            NasConfig config,
            String iloPassword,
            String separateSshPassword,
            String sshKeyPassphrase
    ) throws IOException {
        NasCredentials creds = new NasCredentials(
                config.iloHost(),
                config.iloUsername(),
                iloPassword,
                "",
                sshKeyPassphrase,
                separateSshPassword,
                ""
        );
        testSshConnection(config, creds);
    }

    // --- VSP Watch & Interactive Two-Phase Unlock ---

    public boolean isVspConnected() {
        return vspSession.isConnected();
    }

    public boolean isVspWaitingAtUnlockPrompt() {
        return vspSession.isAwaitingUnlockPassphrase();
    }

    /**
     * Submits the {@code dm_crypt} passphrase into an already-open VSP session waiting at the prompt.
     *
     * @return {@code true} if an active VSP session accepted the passphrase.
     */
    public boolean submitUnlockPassphraseToActiveVsp(String passphrase) {
        return vspSession.submitUnlockPassphrase(passphrase);
    }

    public void forceSendPassphraseToActiveVsp(String passphrase) throws IOException {
        vspSession.forceSendPassphraseNow(passphrase);
    }

    /**
     * Attaches to iLO VSP in interactive watch mode: streams live BIOS/boot output and pauses
     * in {@link UnlockState#PROMPTED_FOR_UNLOCK} (yellow state) when {@code unlock disk dm_crypt-0:}
     * appears, waiting for the user to click Unlock.
     */
    public boolean watchVspForPrompt(
            NasConfig config,
            NasCredentials credentials,
            boolean powerOnViaSsh,
            boolean handleMissedPromptOnQuietAttach,
            VspListener listener,
            AtomicBoolean cancelled
    ) throws IOException {
        SshConnectionConfig sshConfig = buildIloSshConfig(config, credentials);
        return vspSession.runVspSession(
                sshConfig,
                config.effectiveUnlockPromptPattern(),
                config.effectiveLoginReadyPattern(),
                null,
                powerOnViaSsh,
                true,
                handleMissedPromptOnQuietAttach,
                () -> isNasOsSshReady(config, credentials),
                listener,
                cancelled
        );
    }

    /**
     * Powers on the NAS via Redfish (when {@code powerOnFirst} is true and the server is off),
     * then attaches to VSP over SSH to watch boot output and unlock {@code dm_crypt-0}.
     */
    public boolean startAndUnlock(
            NasConfig config,
            NasCredentials credentials,
            boolean powerOnFirst,
            VspListener listener,
            AtomicBoolean cancelled
    ) throws IOException, RedfishException {
        boolean powerOnViaSsh = false;
        String targetUrl = !credentials.connectionUrl().isBlank() ? credentials.connectionUrl() : config.iloHost();
        String user = !credentials.iloUsername().isBlank() ? credentials.iloUsername() : config.iloUsername();

        if (powerOnFirst) {
            if (credentials.hasIloPassword()) {
                listener.onStateChanged(UnlockState.CHECKING_STATUS, "Checking power state via Redfish...");
                listener.onLog("Checking server power state via Redfish (" + IloTarget.parse(targetUrl).redfishBaseUrl() + ")");
                try (RedfishClient client = new RedfishClient(targetUrl, config.trustSelfSignedTls())) {
                    client.login(user, credentials.iloPassword());
                    NasStatus status = client.fetchStatus();
                    listener.onLog("Current power state: " + status.powerState() + " (POST: " + status.postState() + ")");
                    if (cancelled.get()) {
                        listener.onStateChanged(UnlockState.CANCELLED, "Cancelled before power-on.");
                        return false;
                    }
                    if (!status.isPoweredOn()) {
                        listener.onStateChanged(UnlockState.POWERING_ON, "Sending Redfish Power On...");
                        listener.onLog("Server is off — sending Redfish Power On command");
                        client.sendPowerAction(PowerAction.ON);
                    } else {
                        listener.onLog("Server is already powered on — proceeding straight to VSP");
                    }
                }
            } else {
                listener.onLog("No Redfish password configured — will send 'power on' over iLO SSH before VSP");
                powerOnViaSsh = true;
            }
        }

        if (cancelled.get()) {
            listener.onStateChanged(UnlockState.CANCELLED, "Cancelled by user.");
            return false;
        }

        // Before touching VSP, check if the NAS OS SSH server is already online (disk already unlocked!)
        if (isNasOsSshReady(config, credentials)) {
            listener.onLog("NAS OS SSH server is already online — main drive is already unlocked!");
            listener.onStateChanged(UnlockState.UNLOCKED, "NAS drive is already unlocked (SSH online).");
            return true;
        }

        SshConnectionConfig sshConfig = buildIloSshConfig(config, credentials);
        return vspSession.runVspSession(
                sshConfig,
                config.effectiveUnlockPromptPattern(),
                config.effectiveLoginReadyPattern(),
                credentials.dmCryptPassphrase(),
                powerOnViaSsh,
                false,
                true,
                () -> isNasOsSshReady(config, credentials),
                listener,
                cancelled
        );
    }

    /**
     * Checks whether the booted NAS Linux OS SSH server is online (and verifies SSH credentials
     * when stored in Keyring) to confirm the encrypted disk has been unlocked.
     */
    private boolean isNasOsSshReady(NasConfig config, NasCredentials credentials) {
        String host = credentials.effectiveNasHost(config, "");
        if (host.isBlank() && credentials.hasIloPassword()) {
            try {
                NasStatus status = fetchStatus(config, credentials);
                host = credentials.effectiveNasHost(config, status.hostName());
            } catch (Exception ignored) {
            }
        }
        if (host.isBlank()) {
            return false;
        }
        if (!nasSshSession.probeSshBanner(host, config.nasOsSshPort(), 1200)) {
            return false;
        }
        if (credentials.isNasSshConfigured(config, host)) {
            try {
                testNasOsSshConnection(config, credentials, host);
                return true;
            } catch (IOException ignored) {
                // During Ubuntu's systemd-networkd-wait-online /run/nologin window, ssh.socket opens TCP 22
                // before non-root logins are permitted; wait until SSH auth succeeds (or 'login:' lands on ttyS0).
                return false;
            }
        }
        return true;
    }

    public boolean startAndUnlock(
            NasConfig config,
            String iloPassword,
            String separateSshPassword,
            String sshKeyPassphrase,
            String dmCryptPassphrase,
            boolean powerOnFirst,
            VspListener listener,
            AtomicBoolean cancelled
    ) throws IOException, RedfishException {
        NasCredentials creds = new NasCredentials(
                config.iloHost(),
                config.iloUsername(),
                iloPassword,
                "",
                sshKeyPassphrase,
                separateSshPassword,
                dmCryptPassphrase
        );
        return startAndUnlock(config, creds, powerOnFirst, listener, cancelled);
    }

    public void sendManualVspInput(String text) throws IOException {
        vspSession.sendManualInput(text);
    }

    public void abortActiveVsp() {
        vspSession.forceDisconnect();
    }

    // --- Step 4: Post-Boot NAS OS SSH ---

    public boolean probeNasOsSsh(NasConfig config, NasCredentials credentials, String fallbackRedfishHostName) {
        String host = credentials.effectiveNasHost(config, fallbackRedfishHostName);
        if (host.isBlank()) {
            return false;
        }
        return nasSshSession.probeSshBanner(host, config.nasOsSshPort(), 1400);
    }

    public void testNasOsSshConnection(NasConfig config, NasCredentials credentials, String fallbackRedfishHostName)
            throws IOException {
        SshConnectionConfig sshCfg = buildNasOsSshConfig(config, credentials, fallbackRedfishHostName);
        nasSshSession.testConnection(sshCfg);
    }

    public void connectNasOsSsh(
            NasConfig config,
            NasCredentials credentials,
            String fallbackRedfishHostName,
            int maxWaitForSshdSeconds,
            Consumer<String> onOutput,
            Consumer<String> onStatus,
            Runnable onDisconnected
    ) throws IOException {
        SshConnectionConfig sshCfg = buildNasOsSshConfig(config, credentials, fallbackRedfishHostName);
        nasSshSession.connectInteractive(sshCfg, maxWaitForSshdSeconds, onOutput, onStatus, onDisconnected);
    }

    public boolean isNasOsSshConnected() {
        return nasSshSession.isConnected();
    }

    public void disconnectNasOsSsh() {
        nasSshSession.disconnect();
    }

    private Optional<String> lookupWithFallback(SecretKey key, String legacySshHost, String legacyRawHost, String legacyUser) {
        Optional<String> profileVal = secretStore.lookupProfile(key);
        if (profileVal.isPresent() && !profileVal.get().isEmpty()) {
            return profileVal;
        }
        if (legacyUser != null && !legacyUser.isBlank()) {
            if (legacyRawHost != null && !legacyRawHost.isBlank()) {
                Optional<String> rawVal = secretStore.lookup(legacyRawHost, legacyUser, key);
                if (rawVal.isPresent() && !rawVal.get().isEmpty()) {
                    return rawVal;
                }
            }
            if (legacySshHost != null && !legacySshHost.isBlank() && !legacySshHost.equals(legacyRawHost)) {
                Optional<String> sshVal = secretStore.lookup(legacySshHost, legacyUser, key);
                if (sshVal.isPresent() && !sshVal.get().isEmpty()) {
                    return sshVal;
                }
            }
        }
        return Optional.empty();
    }

    private void storeOrDeleteProfile(SecretKey key, String value) {
        if (value != null && !value.isEmpty()) {
            secretStore.storeProfile(key, value);
        } else {
            secretStore.deleteProfile(key);
        }
    }

    private void cleanupLegacyKey(SecretKey key, String legacySshHost, String legacyRawHost, String legacyUser) {
        if (legacyUser == null || legacyUser.isBlank()) {
            return;
        }
        if (legacyRawHost != null && !legacyRawHost.isBlank()) {
            secretStore.delete(legacyRawHost, legacyUser, key);
        }
        if (legacySshHost != null && !legacySshHost.isBlank() && !legacySshHost.equals(legacyRawHost)) {
            secretStore.delete(legacySshHost, legacyUser, key);
        }
    }

    private static SshConnectionConfig buildIloSshConfig(NasConfig config, NasCredentials credentials) {
        String targetUrl = !credentials.connectionUrl().isBlank() ? credentials.connectionUrl() : config.iloHost();
        String sshHost = IloTarget.parse(targetUrl).sshHost();
        String user = !credentials.iloUsername().isBlank() ? credentials.iloUsername() : config.iloUsername();
        String effectiveSshPassword = (config.sshAuthMethod() == SshAuthMethod.PASSWORD)
                ? credentials.effectiveSshPassword(config.useSharedIloPasswordForSsh())
                : null;
        String fallbackPassword = (config.sshAuthMethod() != SshAuthMethod.PASSWORD
                && config.useSharedIloPasswordForSsh()
                && credentials.hasIloPassword())
                ? credentials.iloPassword()
                : null;
        return new SshConnectionConfig(
                sshHost,
                config.sshPort(),
                user,
                config.sshAuthMethod(),
                effectiveSshPassword,
                config.sshPrivateKeyPath(),
                credentials.sshPrivateKey(),
                credentials.sshKeyPassphrase(),
                fallbackPassword,
                SshConnectionConfig.DEFAULT_TIMEOUT_MS
        );
    }

    public SshConnectionConfig buildNasSshConnectionConfig(
            NasConfig config,
            NasCredentials credentials,
            String fallbackRedfishHostName
    ) {
        return buildNasOsSshConfig(config, credentials, fallbackRedfishHostName);
    }

    private static SshConnectionConfig buildNasOsSshConfig(
            NasConfig config,
            NasCredentials credentials,
            String fallbackRedfishHostName
    ) {
        String nasHost = credentials.effectiveNasHost(config, fallbackRedfishHostName);
        String nasUser = credentials.effectiveNasUsername(config);
        String nasPassword = (config.nasOsSshAuthMethod() == SshAuthMethod.PASSWORD)
                ? credentials.effectiveNasPassword(config.useIloPasswordForNasSsh())
                : null;
        String fallbackPassword = (config.nasOsSshAuthMethod() != SshAuthMethod.PASSWORD)
                ? credentials.effectiveNasPassword(config.useIloPasswordForNasSsh())
                : null;
        if (fallbackPassword != null && fallbackPassword.isEmpty()) {
            fallbackPassword = null;
        }
        String keyPath = (config.nasOsPrivateKeyPath() != null && !config.nasOsPrivateKeyPath().isBlank())
                ? config.nasOsPrivateKeyPath()
                : config.sshPrivateKeyPath();
        return new SshConnectionConfig(
                nasHost,
                config.nasOsSshPort(),
                nasUser,
                config.nasOsSshAuthMethod(),
                nasPassword,
                keyPath,
                credentials.sshPrivateKey(),
                credentials.sshKeyPassphrase(),
                fallbackPassword,
                SshConnectionConfig.DEFAULT_TIMEOUT_MS
        );
    }

    @Override
    public void close() {
        nasSshSession.disconnect();
        vspSession.forceDisconnect();
        if (secretStore instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception ignored) {
            }
        }
    }
}

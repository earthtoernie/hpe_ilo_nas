package com.earthtoernie.ilo;

import com.earthtoernie.ilo.config.ConfigStore;
import com.earthtoernie.ilo.config.NasConfig;
import com.earthtoernie.ilo.config.SshAuthMethod;
import com.earthtoernie.ilo.model.NasStatus;
import com.earthtoernie.ilo.model.PowerAction;
import com.earthtoernie.ilo.model.UnlockState;
import com.earthtoernie.ilo.redfish.RedfishClient;
import com.earthtoernie.ilo.redfish.RedfishException;
import com.earthtoernie.ilo.redfish.RedfishParser;
import com.earthtoernie.ilo.secrets.SecretKey;
import com.earthtoernie.ilo.secrets.SecretStore;
import com.earthtoernie.ilo.secrets.SecretStoreFactory;
import com.earthtoernie.ilo.ssh.SshConnectionConfig;
import com.earthtoernie.ilo.ssh.VspListener;
import com.earthtoernie.ilo.ssh.VspSession;

import java.io.IOException;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Main backend facade coordinating Redfish status/power control, SSH VSP unlock,
 * configuration persistence, and Ubuntu GNOME Keyring secrets.
 */
public class NasManagerService implements AutoCloseable {

    private final ConfigStore configStore;
    private final SecretStore secretStore;
    private final VspSession vspSession;

    public NasManagerService() {
        this(new ConfigStore(), SecretStoreFactory.createDefault(), new VspSession());
    }

    public NasManagerService(ConfigStore configStore, SecretStore secretStore, VspSession vspSession) {
        this.configStore = configStore;
        this.secretStore = secretStore;
        this.vspSession = vspSession;
    }

    public ConfigStore getConfigStore() {
        return configStore;
    }

    public SecretStore getSecretStore() {
        return secretStore;
    }

    public NasConfig loadConfig() {
        return configStore.load();
    }

    public void saveConfig(NasConfig config) throws IOException {
        configStore.save(config);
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

    public RedfishParser.ServiceRootInfo probeIlo(String host, boolean trustSelfSignedTls) throws RedfishException {
        try (RedfishClient client = new RedfishClient(host, trustSelfSignedTls)) {
            return client.probeServiceRoot();
        }
    }

    public NasStatus fetchStatus(NasConfig config, String iloPassword) throws RedfishException {
        try (RedfishClient client = new RedfishClient(config.iloHost(), config.trustSelfSignedTls())) {
            client.login(config.iloUsername(), iloPassword);
            return client.fetchStatus();
        }
    }

    public void sendPowerAction(NasConfig config, String iloPassword, PowerAction action) throws RedfishException {
        try (RedfishClient client = new RedfishClient(config.iloHost(), config.trustSelfSignedTls())) {
            client.login(config.iloUsername(), iloPassword);
            client.sendPowerAction(action);
        }
    }

    public void testSshConnection(
            NasConfig config,
            String iloPassword,
            String separateSshPassword,
            String sshKeyPassphrase
    ) throws IOException {
        SshConnectionConfig sshConfig = buildSshConfig(config, iloPassword, separateSshPassword, sshKeyPassphrase);
        vspSession.testConnection(sshConfig);
    }

    /**
     * Powers on the NAS via Redfish (when {@code powerOnFirst} is true and the server is off),
     * then attaches to VSP over SSH to watch boot output and unlock {@code dm_crypt-0}.
     */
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
        boolean powerOnViaSsh = false;

        if (powerOnFirst) {
            if (iloPassword != null && !iloPassword.isEmpty()) {
                listener.onStateChanged(UnlockState.CHECKING_STATUS, "Checking power state via Redfish...");
                listener.onLog("Checking server power state via Redfish (" + config.iloHost() + ")");
                try (RedfishClient client = new RedfishClient(config.iloHost(), config.trustSelfSignedTls())) {
                    client.login(config.iloUsername(), iloPassword);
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
                // If user has no Redfish password configured and is using SSH key only, fall back to SSH 'power on'
                listener.onLog("No Redfish password provided — will send 'power on' over iLO SSH before VSP");
                powerOnViaSsh = true;
            }
        }

        if (cancelled.get()) {
            listener.onStateChanged(UnlockState.CANCELLED, "Cancelled by user.");
            return false;
        }

        SshConnectionConfig sshConfig = buildSshConfig(config, iloPassword, separateSshPassword, sshKeyPassphrase);
        return vspSession.runVspUnlock(
                sshConfig,
                config.unlockPromptPattern(),
                config.loginReadyPattern(),
                dmCryptPassphrase,
                powerOnViaSsh,
                listener,
                cancelled
        );
    }

    public void sendManualVspInput(String text) throws IOException {
        vspSession.sendManualInput(text);
    }

    public void abortActiveVsp() {
        vspSession.forceDisconnect();
    }

    private static SshConnectionConfig buildSshConfig(
            NasConfig config,
            String iloPassword,
            String separateSshPassword,
            String sshKeyPassphrase
    ) {
        String effectiveSshPassword = (config.sshAuthMethod() == SshAuthMethod.PASSWORD)
                ? (config.useSharedIloPasswordForSsh() ? iloPassword : separateSshPassword)
                : null;
        return new SshConnectionConfig(
                config.iloHost(),
                config.sshPort(),
                config.iloUsername(),
                config.sshAuthMethod(),
                effectiveSshPassword,
                config.sshPrivateKeyPath(),
                sshKeyPassphrase,
                SshConnectionConfig.DEFAULT_TIMEOUT_MS
        );
    }

    @Override
    public void close() {
        vspSession.forceDisconnect();
        if (secretStore instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception ignored) {
            }
        }
    }
}

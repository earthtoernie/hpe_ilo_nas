package com.earthtoernie.ilo;

import com.earthtoernie.ilo.config.ConfigStore;
import com.earthtoernie.ilo.config.NasConfig;
import com.earthtoernie.ilo.config.SshAuthMethod;
import com.earthtoernie.ilo.secrets.InMemorySecretStore;
import com.earthtoernie.ilo.secrets.NasCredentials;
import com.earthtoernie.ilo.secrets.SecretKey;
import com.earthtoernie.ilo.secrets.StoredSecretStatus;
import com.earthtoernie.ilo.ssh.VspSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class NasManagerServiceSecretsTest {

    @Test
    void storesLoadsInspectsAndUpdatesAllFourStageCredentials(@TempDir Path tempDir) throws Exception {
        ConfigStore configStore = new ConfigStore(tempDir.resolve("config.properties"));
        InMemorySecretStore secretStore = new InMemorySecretStore();

        try (NasManagerService svc = new NasManagerService(configStore, secretStore, new VspSession())) {
            NasConfig cfg = new NasConfig(
                    "https://192.168.1.50",
                    "Administrator",
                    22,
                    true,
                    SshAuthMethod.SSH_KEY_STORED,
                    "",
                    false,
                    "",
                    "",
                    "192.168.1.60",
                    "administrator",
                    22,
                    SshAuthMethod.PASSWORD,
                    "",
                    false,
                    false,
                    15,
                    true,
                    true,
                    true,
                    true
            );
            NasCredentials creds = new NasCredentials(
                    "https://192.168.1.50",
                    "Administrator",
                    "ilo-secret-pw",
                    "-----BEGIN OPENSSH PRIVATE KEY-----\nabc123\n-----END OPENSSH PRIVATE KEY-----",
                    "key-pass-123",
                    "separate-ssh-pw",
                    "luks-disk-secret",
                    "192.168.1.60",
                    "administrator",
                    "nas-admin-pw"
            );

            NasConfig savedCfg = svc.saveConfigAndCredentials(cfg, creds);
            assertEquals("https://192.168.1.50", savedCfg.iloHost());
            assertEquals("192.168.1.60", savedCfg.nasOsHost());

            NasConfig reloadedCfg = svc.loadConfig();
            NasCredentials reloadedCreds = svc.loadCredentials(reloadedCfg);
            assertEquals(creds, reloadedCreds);
            assertTrue(reloadedCreds.isNasSshConfigured(reloadedCfg, ""));

            List<StoredSecretStatus> statuses = svc.inspectStoredSecrets(reloadedCfg);
            assertEquals(SecretKey.values().length, statuses.size());
            assertTrue(statuses.stream().allMatch(StoredSecretStatus::stored));

            // Changing the connection URL and NAS IP updates cleanly without losing secrets
            NasCredentials movedUrlCreds = new NasCredentials(
                    "https://10.0.10.25",
                    "nasadmin",
                    reloadedCreds.iloPassword(),
                    reloadedCreds.sshPrivateKey(),
                    reloadedCreds.sshKeyPassphrase(),
                    reloadedCreds.separateSshPassword(),
                    reloadedCreds.dmCryptPassphrase(),
                    "10.0.10.26",
                    "administrator",
                    reloadedCreds.nasOsPassword()
            );
            svc.saveConfigAndCredentials(reloadedCfg, movedUrlCreds);

            NasConfig afterMoveCfg = svc.loadConfig();
            assertEquals("https://10.0.10.25", afterMoveCfg.iloHost());
            assertEquals("10.0.10.26", afterMoveCfg.nasOsHost());
            assertEquals("nas-admin-pw", svc.loadCredentials(afterMoveCfg).nasOsPassword());

            // Deleting a single secret removes only that slot
            svc.deleteStoredSecret(afterMoveCfg, SecretKey.DMCRYPT_PASSPHRASE);
            assertEquals("", svc.loadCredentials(afterMoveCfg).dmCryptPassphrase());
            assertEquals("nas-admin-pw", svc.loadCredentials(afterMoveCfg).nasOsPassword());

            // Clearing all removes every slot
            svc.clearAllStoredSecrets(afterMoveCfg);
            assertTrue(svc.inspectStoredSecrets(afterMoveCfg).stream().noneMatch(StoredSecretStatus::stored));
        }
    }

    @Test
    void migratesLegacyHostUserSecretsTransparently(@TempDir Path tempDir) throws Exception {
        ConfigStore configStore = new ConfigStore(tempDir.resolve("config.properties"));
        InMemorySecretStore secretStore = new InMemorySecretStore();

        try (NasManagerService svc = new NasManagerService(configStore, secretStore, new VspSession())) {
            NasConfig legacyCfg = NasConfig.defaults().withConnectionTarget("ilo.localdomain", "Administrator");
            configStore.save(legacyCfg);

            secretStore.store("ilo.localdomain", "Administrator", SecretKey.ILO_PASSWORD, "legacy-ilo-pw");

            NasCredentials loaded = svc.loadCredentials(legacyCfg);
            assertEquals("legacy-ilo-pw", loaded.iloPassword());

            svc.saveConfigAndCredentials(legacyCfg, loaded);
            assertTrue(secretStore.lookup("ilo.localdomain", "Administrator", SecretKey.ILO_PASSWORD).isEmpty());
            assertEquals("legacy-ilo-pw", secretStore.lookupProfile(SecretKey.ILO_PASSWORD).orElse(""));
        }
    }

    @Test
    void loadProfileStateAndNasSshFallbackWorkInSinglePass(@TempDir Path tempDir) throws Exception {
        ConfigStore configStore = new ConfigStore(tempDir.resolve("config.properties"));
        InMemorySecretStore secretStore = new InMemorySecretStore();

        try (NasManagerService svc = new NasManagerService(configStore, secretStore, new VspSession())) {
            NasConfig cfg = new NasConfig(
                    "https://ilo.localdomain",
                    "Administrator",
                    22,
                    true,
                    SshAuthMethod.SSH_KEY_AGENT,
                    "",
                    true,
                    "",
                    "",
                    "nas.localdomain",
                    "administrator",
                    22,
                    SshAuthMethod.SSH_KEY_AGENT,
                    "",
                    true,
                    false,
                    15,
                    true,
                    true,
                    true,
                    true
            );
            NasCredentials creds = new NasCredentials(
                    "https://ilo.localdomain",
                    "Administrator",
                    "shared-vault-pw",
                    "",
                    "",
                    "",
                    "boot-luks-pw",
                    "nas.localdomain",
                    "administrator",
                    ""
            );
            svc.saveConfigAndCredentials(cfg, creds);

            NasManagerService.LoadedProfileState state = svc.loadProfileState();
            assertEquals("https://ilo.localdomain", state.config().iloHost());
            assertEquals("nas.localdomain", state.config().nasOsHost());
            assertEquals("shared-vault-pw", state.credentials().iloPassword());
            assertEquals("boot-luks-pw", state.credentials().dmCryptPassphrase());
            assertEquals(SecretKey.values().length, state.statuses().size());

            var nasSshCfg = svc.buildNasSshConnectionConfig(state.config(), state.credentials(), "");
            assertEquals("shared-vault-pw", nasSshCfg.fallbackPassword());
        }
    }
}

package com.earthtoernie.ilo.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ConfigStoreTest {

    @Test
    void roundTripsConfigSettings(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("config.properties");
        ConfigStore store = new ConfigStore(file);

        NasConfig original = new NasConfig(
                "https://192.168.1.50",
                "nasadmin",
                2222,
                false,
                SshAuthMethod.SSH_KEY_STORED,
                "/home/testuser/.ssh/ilo_key",
                false,
                "Please unlock disk:",
                "ubuntu login:",
                true,
                30,
                true,
                true,
                false
        );

        store.save(original);
        NasConfig loaded = store.load();
        assertEquals(original, loaded);
    }

    @Test
    void readsLegacyRememberIloPasswordPropertyAndMigratesOldUnlockPrompt(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("legacy-config.properties");
        Files.writeString(file, """
                ilo.host=192.168.1.99
                ilo.username=Administrator
                vsp.unlockPrompt=unlock disk dm_crypt-0:
                vsp.loginReady=login:
                keyring.rememberIloPassword=false
                keyring.rememberDmCryptPassphrase=true
                """);

        ConfigStore store = new ConfigStore(file);
        NasConfig loaded = store.load();
        assertEquals("192.168.1.99", loaded.iloHost());
        assertEquals("", loaded.unlockPromptPattern());
        assertEquals("Please enter passphrase for disk", loaded.effectiveUnlockPromptPattern());
        assertEquals("", loaded.loginReadyPattern());
        assertEquals("login:", loaded.effectiveLoginReadyPattern());
        assertFalse(loaded.rememberIloCredentials());
        assertTrue(loaded.rememberSshCredentials());
        assertTrue(loaded.rememberDmCryptPassphrase());
    }
}

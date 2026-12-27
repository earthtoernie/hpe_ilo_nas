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
    void readsLegacyRememberIloPasswordProperty(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("legacy-config.properties");
        Files.writeString(file, """
                ilo.host=192.168.1.99
                ilo.username=Administrator
                keyring.rememberIloPassword=false
                keyring.rememberDmCryptPassphrase=true
                """);

        ConfigStore store = new ConfigStore(file);
        NasConfig loaded = store.load();
        assertEquals("192.168.1.99", loaded.iloHost());
        assertFalse(loaded.rememberIloCredentials());
        assertTrue(loaded.rememberSshCredentials());
        assertTrue(loaded.rememberDmCryptPassphrase());
    }
}

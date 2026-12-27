package com.earthtoernie.ilo.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ConfigStoreTest {

    @Test
    void roundTripsConfigSettings(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("config.properties");
        ConfigStore store = new ConfigStore(file);

        NasConfig original = new NasConfig(
                "192.168.1.50",
                "nasadmin",
                2222,
                false,
                SshAuthMethod.SSH_KEY_FILE,
                "/home/testuser/.ssh/ilo_key",
                false,
                "Please unlock disk:",
                "ubuntu login:",
                true,
                30,
                true,
                true
        );

        store.save(original);
        NasConfig loaded = store.load();
        assertEquals(original, loaded);
    }
}

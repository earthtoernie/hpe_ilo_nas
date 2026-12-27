package com.earthtoernie.nas.runner.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class RunnerProfileStoreTest {

    @Test
    void roundTripsProfileAndDrivesEnvFile(@TempDir Path tempDir) throws Exception {
        RunnerProfileStore store = new RunnerProfileStore(tempDir.resolve("script-runner.properties"));
        RunnerProfileConfig custom = new RunnerProfileConfig(
                "ubuntu-luks-rsync",
                "/home/administrator/scripts",
                "/dev/disk/by-id/ata-CustomDataSSD",
                "nasdrive",
                "/mnt/nasdrive",
                "/dev/disk/by-id/ata-CustomBackupSSD",
                "backupdrive",
                "/mnt/backupdrive",
                "nasuser"
        );

        store.save(custom);
        RunnerProfileConfig loaded = store.load();
        assertEquals(custom, loaded);

        String envFile = loaded.toDrivesEnvFileContent();
        RunnerProfileConfig merged = RunnerProfileConfig.mergeFromDrivesEnvText(RunnerProfileConfig.defaults(), envFile);
        assertEquals(custom, merged);
    }
}

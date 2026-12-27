package com.earthtoernie.ilo.secrets;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class LibSecretStoreTest {

    @Test
    void storesLooksUpAndDeletesInUbuntuKeyringWhenAvailable() {
        Optional<LibSecretStore> maybeStore = LibSecretStore.tryCreate();
        Assumptions.assumeTrue(maybeStore.isPresent(), "libsecret-1.so.0 not available on this host");

        String testHost = "unit-test-" + UUID.randomUUID() + ".invalid";
        String testUser = "junit";
        String secretValue = "test-secret-" + UUID.randomUUID();

        try (LibSecretStore store = maybeStore.get()) {
            assertTrue(store.isPersistent());
            assertTrue(store.lookup(testHost, testUser, SecretKey.ILO_PASSWORD).isEmpty());

            store.store(testHost, testUser, SecretKey.ILO_PASSWORD, secretValue);
            assertEquals(Optional.of(secretValue), store.lookup(testHost, testUser, SecretKey.ILO_PASSWORD));

            store.delete(testHost, testUser, SecretKey.ILO_PASSWORD);
            assertTrue(store.lookup(testHost, testUser, SecretKey.ILO_PASSWORD).isEmpty());
        }
    }
}

package com.earthtoernie.ilo.secrets;

import java.util.Optional;

/**
 * Abstraction for storing and retrieving credentials securely (Ubuntu GNOME Keyring via libsecret,
 * or an in-memory fallback when no system keyring is available).
 */
public interface SecretStore {

    String PROFILE_SCOPE_HOST = "profile:default";
    String PROFILE_SCOPE_USER = "default";

    Optional<String> lookup(String host, String username, SecretKey key);

    void store(String host, String username, SecretKey key, String secret);

    void delete(String host, String username, SecretKey key);

    default Optional<String> lookupProfile(SecretKey key) {
        return lookup(PROFILE_SCOPE_HOST, PROFILE_SCOPE_USER, key);
    }

    default void storeProfile(SecretKey key, String secret) {
        store(PROFILE_SCOPE_HOST, PROFILE_SCOPE_USER, key, secret);
    }

    default void deleteProfile(SecretKey key) {
        delete(PROFILE_SCOPE_HOST, PROFILE_SCOPE_USER, key);
    }

    boolean isPersistent();

    String backendName();
}

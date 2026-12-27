package com.earthtoernie.ilo.secrets;

import java.util.Optional;

/**
 * Abstraction for storing and retrieving credentials securely (Ubuntu GNOME Keyring via libsecret,
 * or an in-memory fallback when no system keyring is available).
 */
public interface SecretStore {

    Optional<String> lookup(String host, String username, SecretKey key);

    void store(String host, String username, SecretKey key, String secret);

    void delete(String host, String username, SecretKey key);

    boolean isPersistent();

    String backendName();
}

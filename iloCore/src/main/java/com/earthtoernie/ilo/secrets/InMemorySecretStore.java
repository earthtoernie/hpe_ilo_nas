package com.earthtoernie.ilo.secrets;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Session-only fallback secret store used when libsecret / GNOME Keyring is unavailable.
 */
public class InMemorySecretStore implements SecretStore {

    private final Map<String, String> secrets = new ConcurrentHashMap<>();

    @Override
    public Optional<String> lookup(String host, String username, SecretKey key) {
        return Optional.ofNullable(secrets.get(composeKey(host, username, key)));
    }

    @Override
    public void store(String host, String username, SecretKey key, String secret) {
        if (secret == null || secret.isEmpty()) {
            delete(host, username, key);
            return;
        }
        secrets.put(composeKey(host, username, key), secret);
    }

    @Override
    public void delete(String host, String username, SecretKey key) {
        secrets.remove(composeKey(host, username, key));
    }

    @Override
    public boolean isPersistent() {
        return false;
    }

    @Override
    public String backendName() {
        return "In-Memory (Session Only)";
    }

    private static String composeKey(String host, String username, SecretKey key) {
        String normHost = host == null ? "" : host.trim().toLowerCase();
        String normUser = username == null ? "" : username.trim().toLowerCase();
        return normHost + "|" + normUser + "|" + key.id();
    }
}

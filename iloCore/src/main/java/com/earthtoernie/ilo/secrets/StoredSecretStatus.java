package com.earthtoernie.ilo.secrets;

/**
 * Snapshot of a single credential slot in the {@link SecretStore} for UI inspection.
 */
public record StoredSecretStatus(
        SecretKey key,
        boolean stored,
        String preview
) {
    public static StoredSecretStatus fromStoredValue(SecretKey key, String storedValue) {
        if (storedValue == null || storedValue.isEmpty()) {
            return new StoredSecretStatus(key, false, "—");
        }
        if (!key.sensitive()) {
            return new StoredSecretStatus(key, true, storedValue);
        }
        if (key == SecretKey.SSH_PRIVATE_KEY) {
            String firstLine = storedValue.lines()
                    .map(String::trim)
                    .filter(line -> !line.isEmpty())
                    .findFirst()
                    .orElse("Private Key");
            String kind = firstLine.replace("-----BEGIN", "").replace("-----", "").trim();
            if (kind.isEmpty()) {
                kind = "Private Key";
            }
            return new StoredSecretStatus(key, true, kind + " (" + storedValue.length() + " chars)");
        }
        return new StoredSecretStatus(key, true, "•••••••• (" + storedValue.length() + " chars)");
    }
}

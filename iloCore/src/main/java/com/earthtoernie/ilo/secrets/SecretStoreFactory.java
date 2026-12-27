package com.earthtoernie.ilo.secrets;

public final class SecretStoreFactory {
    private SecretStoreFactory() {}

    public static SecretStore createDefault() {
        return LibSecretStore.tryCreate()
                .<SecretStore>map(store -> store)
                .orElseGet(InMemorySecretStore::new);
    }
}

package com.earthtoernie.ilo.ssh;

import com.earthtoernie.ilo.config.SshAuthMethod;

public record SshConnectionConfig(
        String host,
        int port,
        String username,
        SshAuthMethod authMethod,
        String password,
        String privateKeyPath,
        String privateKeyContent,
        String privateKeyPassphrase,
        String fallbackPassword,
        int connectTimeoutMs
) {
    public static final int DEFAULT_TIMEOUT_MS = 15_000;

    public SshConnectionConfig(
            String host,
            int port,
            String username,
            SshAuthMethod authMethod,
            String password,
            String privateKeyPath,
            String privateKeyContent,
            String privateKeyPassphrase,
            int connectTimeoutMs
    ) {
        this(host, port, username, authMethod, password, privateKeyPath, privateKeyContent, privateKeyPassphrase, null, connectTimeoutMs);
    }

    public SshConnectionConfig(
            String host,
            int port,
            String username,
            SshAuthMethod authMethod,
            String password,
            String privateKeyPath,
            String privateKeyPassphrase,
            int connectTimeoutMs
    ) {
        this(host, port, username, authMethod, password, privateKeyPath, null, privateKeyPassphrase, null, connectTimeoutMs);
    }

    public SshConnectionConfig asPasswordFallbackSession() {
        return new SshConnectionConfig(
                host,
                port,
                username,
                SshAuthMethod.PASSWORD,
                fallbackPassword,
                null,
                null,
                null,
                null,
                connectTimeoutMs
        );
    }
}

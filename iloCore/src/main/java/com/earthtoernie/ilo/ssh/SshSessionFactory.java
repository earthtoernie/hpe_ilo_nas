package com.earthtoernie.ilo.ssh;

import com.earthtoernie.ilo.config.IloTarget;
import com.earthtoernie.ilo.config.SshAuthMethod;
import com.jcraft.jsch.AgentIdentityRepository;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.SSHAgentConnector;
import com.jcraft.jsch.Session;
import com.jcraft.jsch.UIKeyboardInteractive;
import com.jcraft.jsch.UnixDomainSocketFactory;
import com.jcraft.jsch.UserInfo;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Shared JSch session builder supporting in-keyring private keys, key files,
 * system {@code ssh-agent}, and password / keyboard-interactive authentication.
 */
public final class SshSessionFactory {

    private SshSessionFactory() {}

    public static Session openSession(SshConnectionConfig config) throws JSchException, IOException {
        String sshHost = IloTarget.parse(config.host()).sshHost();
        if (sshHost.isBlank()) {
            throw new IOException("SSH host / URL is empty.");
        }
        if (config.username() == null || config.username().isBlank()) {
            throw new IOException("SSH username is empty.");
        }

        JSch jsch = new JSch();
        Properties sshProps = new Properties();
        sshProps.put("StrictHostKeyChecking", "no");

        SshAuthMethod method = config.authMethod();
        switch (method) {
            case SSH_KEY_STORED -> {
                addInMemoryIdentity(jsch, config.privateKeyContent(), config.privateKeyPassphrase());
                sshProps.put("PreferredAuthentications", "publickey");
            }
            case SSH_KEY_AGENT -> {
                String authSock = System.getenv("SSH_AUTH_SOCK");
                if (authSock == null || authSock.isBlank()) {
                    throw new IOException("SSH_AUTH_SOCK is not set. Ensure ssh-agent is running, or choose an SSH Key (Keyring / File) or Password.");
                }
                try {
                    SSHAgentConnector connector = new SSHAgentConnector(new UnixDomainSocketFactory(), Path.of(authSock));
                    jsch.setIdentityRepository(new AgentIdentityRepository(connector));
                } catch (Exception e) {
                    throw new IOException("Could not connect to ssh-agent at " + authSock + ": " + e.getMessage(), e);
                }
                sshProps.put("PreferredAuthentications", "publickey");
            }
            case SSH_KEY_FILE -> {
                if (config.privateKeyPath() == null || config.privateKeyPath().isBlank()) {
                    throw new IOException("No SSH private key file selected.");
                }
                Path keyPath = Path.of(expandTilde(config.privateKeyPath()));
                if (!Files.isReadable(keyPath)) {
                    throw new IOException("SSH private key file is not readable: " + keyPath);
                }
                if (config.privateKeyPassphrase() != null && !config.privateKeyPassphrase().isEmpty()) {
                    jsch.addIdentity(keyPath.toString(), config.privateKeyPassphrase());
                } else {
                    jsch.addIdentity(keyPath.toString());
                }
                sshProps.put("PreferredAuthentications", "publickey");
            }
            case PASSWORD -> {
                if (config.password() == null || config.password().isEmpty()) {
                    throw new IOException("SSH password is empty. Configure it in Connection & Secrets.");
                }
                sshProps.put("PreferredAuthentications", "password,keyboard-interactive");
            }
        }

        Session session = jsch.getSession(config.username(), sshHost, config.port());
        session.setConfig(sshProps);
        session.setServerAliveInterval(10_000);
        session.setServerAliveCountMax(3);

        if (method == SshAuthMethod.PASSWORD) {
            session.setPassword(config.password());
            session.setUserInfo(new PasswordUserInfo(config.password()));
        }

        session.connect(config.connectTimeoutMs());
        return session;
    }

    public static void addInMemoryIdentity(JSch jsch, String privateKeyContent, String passphrase)
            throws IOException, JSchException {
        if (privateKeyContent == null || privateKeyContent.isBlank()) {
            throw new IOException("No SSH private key stored in Keyring. Paste or import a private key in Connection & Secrets.");
        }
        byte[] keyBytes = normalizePemBytes(privateKeyContent);
        byte[] passBytes = (passphrase != null && !passphrase.isEmpty())
                ? passphrase.getBytes(StandardCharsets.UTF_8)
                : null;
        jsch.addIdentity("keyring-ssh-key", keyBytes, null, passBytes);
    }

    private static byte[] normalizePemBytes(String content) {
        String normalized = content.strip().replace("\r\n", "\n").replace('\r', '\n') + "\n";
        return normalized.getBytes(StandardCharsets.UTF_8);
    }

    private static String expandTilde(String path) {
        if (path.startsWith("~/")) {
            return System.getProperty("user.home") + path.substring(1);
        }
        return path;
    }

    private record PasswordUserInfo(String password) implements UserInfo, UIKeyboardInteractive {
        @Override public String getPassphrase() { return null; }
        @Override public String getPassword() { return password; }
        @Override public boolean promptPassword(String message) { return true; }
        @Override public boolean promptPassphrase(String message) { return false; }
        @Override public boolean promptYesNo(String message) { return true; }
        @Override public void showMessage(String message) {}

        @Override
        public String[] promptKeyboardInteractive(
                String destination, String name, String instruction, String[] prompt, boolean[] echo
        ) {
            if (prompt == null || prompt.length == 0) {
                return new String[0];
            }
            String[] answers = new String[prompt.length];
            for (int i = 0; i < prompt.length; i++) {
                answers[i] = password;
            }
            return answers;
        }
    }
}

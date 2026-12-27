package com.earthtoernie.ilo.ssh;

import com.earthtoernie.ilo.config.SshAuthMethod;
import com.earthtoernie.ilo.model.UnlockState;
import com.jcraft.jsch.AgentIdentityRepository;
import com.jcraft.jsch.ChannelShell;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.SSHAgentConnector;
import com.jcraft.jsch.Session;
import com.jcraft.jsch.UIKeyboardInteractive;
import com.jcraft.jsch.UnixDomainSocketFactory;
import com.jcraft.jsch.UserInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Pure-Java SSH session manager for HPE iLO Virtual Serial Port (VSP).
 * Supports ssh-agent (Ubuntu GNOME Keyring), private key files, and password/keyboard-interactive auth.
 */
public class VspSession {
    private static final Logger log = LoggerFactory.getLogger(VspSession.class);

    private volatile VspAutomation activeAutomation;
    private volatile Session activeSession;
    private volatile ChannelShell activeChannel;

    public void testConnection(SshConnectionConfig config) throws IOException {
        Session session = null;
        try {
            session = openSession(config);
            log.info("SSH connection test succeeded to {}@{}:{} using {}",
                    config.username(), config.host(), config.port(), config.authMethod());
        } catch (JSchException e) {
            throw new IOException("SSH connection failed (" + config.authMethod().getDisplayName() + "): " + e.getMessage(), e);
        } finally {
            if (session != null && session.isConnected()) {
                session.disconnect();
            }
        }
    }

    public boolean runVspUnlock(
            SshConnectionConfig config,
            String unlockPromptPattern,
            String loginReadyPattern,
            String dmCryptPassphrase,
            boolean powerOnViaSsh,
            VspListener listener,
            AtomicBoolean cancelled
    ) throws IOException {
        Session session = null;
        ChannelShell channel = null;
        try {
            listener.onStateChanged(UnlockState.CONNECTING_SSH,
                    "Connecting to " + config.username() + "@" + config.host() + " (" + config.authMethod().getDisplayName() + ")...");
            listener.onLog("Opening SSH connection to " + config.username() + "@" + config.host() + ":" + config.port()
                    + " using " + config.authMethod().getDisplayName());

            session = openSession(config);
            this.activeSession = session;

            channel = (ChannelShell) session.openChannel("shell");
            channel.setPty(true);
            channel.setPtyType("vt100", 120, 40, 960, 640);
            this.activeChannel = channel;

            InputStream in = channel.getInputStream();
            OutputStream out = channel.getOutputStream();
            channel.connect(config.connectTimeoutMs());

            VspAutomation automation = new VspAutomation(
                    unlockPromptPattern,
                    loginReadyPattern,
                    powerOnViaSsh,
                    listener,
                    cancelled
            );
            this.activeAutomation = automation;

            return automation.run(in, out, dmCryptPassphrase);
        } catch (JSchException e) {
            listener.onStateChanged(UnlockState.FAILED, "SSH error: " + e.getMessage());
            listener.onLog("SSH error: " + e.getMessage());
            throw new IOException("SSH VSP failed: " + e.getMessage(), e);
        } finally {
            this.activeAutomation = null;
            if (channel != null && channel.isConnected()) {
                channel.disconnect();
            }
            if (session != null && session.isConnected()) {
                session.disconnect();
            }
            this.activeChannel = null;
            this.activeSession = null;
        }
    }

    public void sendManualInput(String text) throws IOException {
        VspAutomation automation = this.activeAutomation;
        if (automation != null) {
            automation.sendManualInput(text);
        }
    }

    public void forceDisconnect() {
        ChannelShell ch = this.activeChannel;
        if (ch != null && ch.isConnected()) {
            ch.disconnect();
        }
        Session s = this.activeSession;
        if (s != null && s.isConnected()) {
            s.disconnect();
        }
    }

    private Session openSession(SshConnectionConfig config) throws JSchException, IOException {
        JSch jsch = new JSch();
        Properties sshProps = new Properties();
        // Match existing scripts' behavior for local LAN iLO while keeping modern algorithms enabled
        sshProps.put("StrictHostKeyChecking", "no");

        SshAuthMethod method = config.authMethod();
        switch (method) {
            case SSH_KEY_AGENT -> {
                String authSock = System.getenv("SSH_AUTH_SOCK");
                if (authSock == null || authSock.isBlank()) {
                    throw new IOException("SSH_AUTH_SOCK is not set. Ensure ssh-agent / Ubuntu GNOME Keyring SSH agent is running, or choose SSH Private Key File / Password.");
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
                    throw new IOException("SSH password is empty.");
                }
                sshProps.put("PreferredAuthentications", "password,keyboard-interactive");
            }
        }

        Session session = jsch.getSession(config.username(), config.host(), config.port());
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

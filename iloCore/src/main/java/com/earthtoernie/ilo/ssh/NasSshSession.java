package com.earthtoernie.ilo.ssh;

import com.earthtoernie.ilo.config.IloTarget;
import com.jcraft.jsch.ChannelShell;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Session;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

/**
 * Interactive SSH shell manager for the booted NAS Linux OS (e.g. {@code administrator@nas-host}),
 * plus lightweight SSH banner probing to detect whether the unlocked OS is online.
 */
public class NasSshSession {
    private static final Logger log = LoggerFactory.getLogger(NasSshSession.class);

    private volatile Session activeSession;
    private volatile ChannelShell activeChannel;
    private volatile OutputStream activeOut;
    private volatile String connectedEndpoint = "";

    /**
     * Quick non-authenticated TCP + SSH-2.0 banner check to detect whether the NAS Linux OS
     * has finished unlocking its disk and started {@code sshd}.
     */
    public boolean probeSshBanner(String hostOrUrl, int port, int timeoutMs) {
        String host = IloTarget.parse(hostOrUrl).sshHost();
        if (host.isBlank() || port <= 0 || port > 65535) {
            return false;
        }
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), timeoutMs);
            socket.setSoTimeout(Math.min(timeoutMs, 1500));
            byte[] buf = new byte[64];
            int n = socket.getInputStream().read(buf);
            if (n <= 0) {
                return true;
            }
            String banner = new String(buf, 0, n, StandardCharsets.US_ASCII);
            return banner.startsWith("SSH-");
        } catch (IOException e) {
            return false;
        }
    }

    public void testConnection(SshConnectionConfig config) throws IOException {
        Session session = null;
        try {
            session = SshSessionFactory.openSession(config);
            log.info("NAS OS SSH connection test succeeded to {}@{}:{}",
                    config.username(), IloTarget.parse(config.host()).sshHost(), config.port());
        } catch (JSchException e) {
            throw new IOException("NAS SSH connection failed (" + config.authMethod().getDisplayName() + "): " + e.getMessage(), e);
        } finally {
            if (session != null && session.isConnected()) {
                session.disconnect();
            }
        }
    }

    public boolean isConnected() {
        Session s = this.activeSession;
        ChannelShell ch = this.activeChannel;
        return s != null && s.isConnected() && ch != null && ch.isConnected();
    }

    public String getConnectedEndpoint() {
        return isConnected() ? connectedEndpoint : "";
    }

    /**
     * Opens a persistent interactive SSH shell to the NAS OS, retrying briefly if {@code sshd}
     * is still coming up right after disk unlock.
     */
    public void connectInteractive(
            SshConnectionConfig config,
            int maxWaitForSshdSeconds,
            Consumer<String> onOutput,
            Consumer<String> onStatus,
            Runnable onDisconnected
    ) throws IOException {
        disconnect();

        String host = IloTarget.parse(config.host()).sshHost();
        if (host.isBlank()) {
            throw new IOException("NAS OS Host / IP is not configured. Set it in Connection & Secrets (Section 4).");
        }

        long deadline = System.currentTimeMillis() + Math.max(0, maxWaitForSshdSeconds) * 1000L;
        Session session = null;
        while (true) {
            try {
                if (onStatus != null) {
                    onStatus.accept("Connecting SSH to " + config.username() + "@" + host + ":" + config.port() + "...");
                }
                session = SshSessionFactory.openSession(config);
                break;
            } catch (JSchException | IOException e) {
                String msg = e.getMessage() != null ? e.getMessage() : "";
                boolean bootingNologin = msg.contains("/run/nologin")
                        || msg.contains("System is booting up")
                        || msg.contains("finishing systemd boot");
                boolean socketWait = msg.contains("Connection refused")
                        || msg.contains("timeout")
                        || msg.contains("No route")
                        || msg.contains("Connection reset");
                boolean retryable = (bootingNologin || socketWait) && System.currentTimeMillis() < deadline;
                if (!retryable) {
                    throw (e instanceof IOException io)
                            ? io
                            : new IOException("NAS SSH login failed: " + e.getMessage(), e);
                }
                if (onStatus != null) {
                    onStatus.accept(bootingNologin
                            ? "NAS sshd is up — waiting for Ubuntu boot to clear /run/nologin..."
                            : "Waiting for NAS OS sshd on " + host + ":" + config.port() + "...");
                }
                try {
                    Thread.sleep(bootingNologin ? 3000 : 2000);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Interrupted while waiting for NAS SSH.", ie);
                }
            }
        }

        try {
            ChannelShell channel = (ChannelShell) session.openChannel("shell");
            channel.setPty(true);
            channel.setPtyType("vt100", 120, 36, 960, 580);

            InputStream in = channel.getInputStream();
            OutputStream out = channel.getOutputStream();
            channel.connect(config.connectTimeoutMs());

            this.activeSession = session;
            this.activeChannel = channel;
            this.activeOut = out;
            this.connectedEndpoint = config.username() + "@" + host + ":" + config.port();

            Session boundSession = session;
            ChannelShell boundChannel = channel;
            Thread.ofVirtual().name("nas-ssh-reader").start(() -> {
                byte[] buf = new byte[2048];
                try {
                    while (boundSession.isConnected() && boundChannel.isConnected()) {
                        int n = in.read(buf);
                        if (n == -1) {
                            break;
                        }
                        if (n > 0 && onOutput != null) {
                            String raw = new String(buf, 0, n, StandardCharsets.UTF_8);
                            String clean = sanitizeTerminalText(raw);
                            if (!clean.isEmpty()) {
                                onOutput.accept(clean);
                            }
                        }
                    }
                } catch (IOException ignored) {
                } finally {
                    if (this.activeSession == boundSession) {
                        disconnect();
                    }
                    if (onDisconnected != null) {
                        onDisconnected.run();
                    }
                }
            });
        } catch (JSchException e) {
            if (session.isConnected()) {
                session.disconnect();
            }
            throw new IOException("Could not open NAS SSH shell: " + e.getMessage(), e);
        }
    }

    public void sendCommand(String commandLine) throws IOException {
        sendRaw((commandLine == null ? "" : commandLine) + "\n");
    }

    public void sendRaw(String raw) throws IOException {
        OutputStream out = this.activeOut;
        if (out == null || !isConnected()) {
            throw new IOException("No active NAS SSH session.");
        }
        synchronized (out) {
            out.write(raw.getBytes(StandardCharsets.UTF_8));
            out.flush();
        }
    }

    public void disconnect() {
        this.activeOut = null;
        this.connectedEndpoint = "";
        ChannelShell ch = this.activeChannel;
        this.activeChannel = null;
        if (ch != null && ch.isConnected()) {
            ch.disconnect();
        }
        Session s = this.activeSession;
        this.activeSession = null;
        if (s != null && s.isConnected()) {
            s.disconnect();
        }
    }

    static String sanitizeTerminalText(String raw) {
        String stripped = VspAutomation.stripAnsi(raw);
        // Normalize CRLF -> LF, remove BEL and backspace control artifacts for JavaFX TextArea
        return stripped
                .replace("\r\n", "\n")
                .replace("\r", "")
                .replace("\u0007", "");
    }
}

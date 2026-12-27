package com.earthtoernie.ilo.ssh;

import com.earthtoernie.ilo.config.IloTarget;
import com.earthtoernie.ilo.model.UnlockState;
import com.jcraft.jsch.ChannelShell;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Session;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/**
 * Pure-Java SSH session manager for HPE iLO Virtual Serial Port (VSP).
 */
public class VspSession {
    private static final Logger log = LoggerFactory.getLogger(VspSession.class);

    private volatile VspAutomation activeAutomation;
    private volatile Session activeSession;
    private volatile ChannelShell activeChannel;

    public void testConnection(SshConnectionConfig config) throws IOException {
        Session session = null;
        try {
            session = SshSessionFactory.openSession(config);
            log.info("SSH connection test succeeded to {}@{}:{} using {}",
                    config.username(), IloTarget.parse(config.host()).sshHost(), config.port(), config.authMethod());
        } catch (JSchException e) {
            String hint = (config.authMethod() != com.earthtoernie.ilo.config.SshAuthMethod.PASSWORD
                    && e.getMessage() != null && e.getMessage().contains("Auth fail"))
                    ? " (verify your SSH public key is uploaded to HPE iLO, or select 'SSH Password')"
                    : "";
            throw new IOException("SSH connection failed (" + config.authMethod().getDisplayName() + "): "
                    + e.getMessage() + hint, e);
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

    public boolean isAwaitingUnlockPassphrase() {
        VspAutomation automation = this.activeAutomation;
        return isConnected() && automation != null && automation.isAwaitingPassphraseAtPrompt();
    }

    public boolean submitUnlockPassphrase(String passphrase) {
        VspAutomation automation = this.activeAutomation;
        if (automation != null && isConnected()) {
            automation.submitUnlockPassphrase(passphrase);
            return true;
        }
        return false;
    }

    public void forceSendPassphraseNow(String passphrase) throws IOException {
        VspAutomation automation = this.activeAutomation;
        if (automation == null || !isConnected()) {
            throw new IOException("No active VSP session is currently open.");
        }
        automation.forceSendPassphraseNow(passphrase);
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
        return runVspSession(
                config,
                unlockPromptPattern,
                loginReadyPattern,
                dmCryptPassphrase,
                powerOnViaSsh,
                false,
                true,
                () -> false,
                listener,
                cancelled
        );
    }

    public boolean runVspSession(
            SshConnectionConfig config,
            String unlockPromptPattern,
            String loginReadyPattern,
            String dmCryptPassphrase,
            boolean powerOnViaSsh,
            boolean pauseForUserUnlock,
            boolean handleMissedPromptOnQuietAttach,
            BooleanSupplier osReadyProbe,
            VspListener listener,
            AtomicBoolean cancelled
    ) throws IOException {
        Session session = null;
        ChannelShell channel = null;
        String sshHost = IloTarget.parse(config.host()).sshHost();
        try {
            listener.onStateChanged(UnlockState.CONNECTING_SSH,
                    "Connecting to " + config.username() + "@" + sshHost + " (" + config.authMethod().getDisplayName() + ")...");
            listener.onLog("Opening iLO SSH connection to " + config.username() + "@" + sshHost + ":" + config.port()
                    + " using " + config.authMethod().getDisplayName());

            session = SshSessionFactory.openSession(config, true, () ->
                    listener.onLog("iLO SSH key auth was not accepted — falling back to shared iLO password..."));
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
                    pauseForUserUnlock,
                    handleMissedPromptOnQuietAttach,
                    osReadyProbe,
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

    public static void addInMemoryIdentity(JSch jsch, String privateKeyContent, String passphrase)
            throws IOException, JSchException {
        SshSessionFactory.addInMemoryIdentity(jsch, privateKeyContent, passphrase);
    }
}

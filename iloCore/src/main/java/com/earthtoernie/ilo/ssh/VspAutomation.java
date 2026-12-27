package com.earthtoernie.ilo.ssh;

import com.earthtoernie.ilo.model.UnlockState;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/**
 * Pure-Java replacement for the legacy expect scripts.
 *
 * <p>Drives an HPE iLO SSH shell stream: detects {@code />hpiLO->}, optionally runs {@code power on},
 * attaches via {@code vsp}, streams sanitized boot console output to the UI, automatically answers
 * {@code unlock disk dm_crypt-0:} when seen, waits for {@code login:}, and detaches cleanly with
 * {@code ESC ) Enter}.</p>
 */
public class VspAutomation {
    private static final String ILO_PROMPT = "/>hpiLO->";
    private static final int MAX_WINDOW_CHARS = 8192;
    private static final int MAX_UNLOCK_ATTEMPTS = 3;
    private static final Pattern ANSI_ESCAPE = Pattern.compile("\u001B\\[[0-9;?]*[ -/]*[@-~]|\u001B\\][^\u0007]*\u0007");

    private final String unlockPromptPattern;
    private final String loginReadyPattern;
    private final boolean powerOnViaSsh;
    private final VspListener listener;
    private final AtomicBoolean cancelled;

    private volatile OutputStream activeOut;
    private volatile boolean insideVsp;

    public VspAutomation(
            String unlockPromptPattern,
            String loginReadyPattern,
            boolean powerOnViaSsh,
            VspListener listener,
            AtomicBoolean cancelled
    ) {
        this.unlockPromptPattern = (unlockPromptPattern == null || unlockPromptPattern.isBlank())
                ? "unlock disk dm_crypt-0:"
                : unlockPromptPattern;
        this.loginReadyPattern = (loginReadyPattern == null || loginReadyPattern.isBlank())
                ? "login:"
                : loginReadyPattern;
        this.powerOnViaSsh = powerOnViaSsh;
        this.listener = listener != null ? listener : VspListener.noop();
        this.cancelled = cancelled != null ? cancelled : new AtomicBoolean(false);
    }

    /**
     * Runs the interactive VSP automation loop on the provided SSH channel streams.
     *
     * @return {@code true} if the login prompt was reached and VSP was detached cleanly.
     */
    public boolean run(InputStream in, OutputStream out, String dmCryptPassphrase) throws IOException {
        this.activeOut = out;
        boolean powerCommandSent = !powerOnViaSsh;
        boolean vspCommandSent = false;
        int unlockAttempts = 0;

        StringBuilder rollingClean = new StringBuilder();
        int scanCursor = 0;

        byte[] buf = new byte[1024];
        listener.onStateChanged(UnlockState.ATTACHING_VSP, "Waiting for iLO CLI prompt (/>hpiLO->)...");

        while (!cancelled.get()) {
            int read = in.read(buf);
            if (read == -1) {
                break;
            }
            if (read == 0) {
                continue;
            }

            String rawChunk = new String(buf, 0, read, StandardCharsets.UTF_8);
            String cleanChunk = stripAnsi(rawChunk);

            // Never echo the dm_crypt passphrase if the console ever mirrored anything
            String displayChunk = redactPassphrase(cleanChunk, dmCryptPassphrase);
            if (!displayChunk.isEmpty()) {
                listener.onConsoleText(displayChunk);
            }

            rollingClean.append(cleanChunk);
            if (rollingClean.length() > MAX_WINDOW_CHARS) {
                int drop = rollingClean.length() - MAX_WINDOW_CHARS;
                rollingClean.delete(0, drop);
                scanCursor = Math.max(0, scanCursor - drop);
            }

            String unread = rollingClean.substring(scanCursor);

            if (!vspCommandSent) {
                int iloIdx = unread.indexOf(ILO_PROMPT);
                if (iloIdx >= 0) {
                    scanCursor += iloIdx + ILO_PROMPT.length();
                    if (!powerCommandSent) {
                        listener.onStateChanged(UnlockState.POWERING_ON, "Sending 'power on' at iLO prompt...");
                        listener.onLog("iLO prompt detected — sending 'power on'");
                        sendLine(out, "power on");
                        powerCommandSent = true;
                    } else {
                        listener.onStateChanged(UnlockState.WAITING_UNLOCK_PROMPT, "Attaching to VSP console...");
                        listener.onLog("iLO prompt detected — sending 'vsp'");
                        sendLine(out, "vsp");
                        vspCommandSent = true;
                        insideVsp = true;
                    }
                    continue;
                }
            } else {
                int unlockIdx = unread.indexOf(unlockPromptPattern);
                if (unlockIdx >= 0) {
                    scanCursor += unlockIdx + unlockPromptPattern.length();
                    if (dmCryptPassphrase == null || dmCryptPassphrase.isEmpty()) {
                        listener.onLog("Unlock prompt '" + unlockPromptPattern + "' detected, but no passphrase was provided.");
                        listener.onStateChanged(UnlockState.FAILED, "Unlock prompt detected — enter dm_crypt passphrase");
                        detachVsp(out);
                        return false;
                    }
                    unlockAttempts++;
                    if (unlockAttempts > MAX_UNLOCK_ATTEMPTS) {
                        listener.onLog("Unlock prompt appeared more than " + MAX_UNLOCK_ATTEMPTS + " times — aborting to prevent lockout.");
                        listener.onStateChanged(UnlockState.FAILED, "Too many unlock attempts (check passphrase)");
                        detachVsp(out);
                        return false;
                    }
                    listener.onStateChanged(UnlockState.SENDING_PASSPHRASE, "Sending dm_crypt passphrase (attempt " + unlockAttempts + ")...");
                    listener.onLog("Unlock prompt detected — sending dm_crypt passphrase (attempt " + unlockAttempts + ")");
                    sendLine(out, dmCryptPassphrase);
                    listener.onStateChanged(UnlockState.WAITING_LOGIN, "Passphrase sent — waiting for '" + loginReadyPattern + "'...");
                    continue;
                }

                int loginIdx = unread.indexOf(loginReadyPattern);
                if (loginIdx >= 0) {
                    scanCursor += loginIdx + loginReadyPattern.length();
                    listener.onStateChanged(UnlockState.DETACHING_VSP, "Login prompt detected — detaching VSP...");
                    listener.onLog("Login prompt '" + loginReadyPattern + "' detected — sending ESC ) to detach VSP");
                    detachVsp(out);
                    listener.onStateChanged(UnlockState.UNLOCKED, "NAS booted and reached login prompt.");
                    listener.onLog("NAS unlock workflow completed successfully.");
                    return true;
                }
            }
        }

        if (cancelled.get()) {
            listener.onLog("VSP session cancelled by user.");
            if (insideVsp) {
                detachVsp(out);
            }
            listener.onStateChanged(UnlockState.CANCELLED, "Cancelled by user.");
            return false;
        }

        listener.onLog("SSH stream closed before '" + loginReadyPattern + "' was seen.");
        listener.onStateChanged(UnlockState.FAILED, "SSH stream closed unexpectedly.");
        return false;
    }

    public void sendManualInput(String text) throws IOException {
        OutputStream out = this.activeOut;
        if (out != null && text != null) {
            synchronized (out) {
                out.write((text + "\r").getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        }
    }

    private void detachVsp(OutputStream out) {
        try {
            synchronized (out) {
                out.write(0x1B); // ESC
                out.flush();
            }
            Thread.sleep(150);
            synchronized (out) {
                out.write(")\r".getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
            insideVsp = false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException ignored) {
            // Stream may already be closing
        }
    }

    private static void sendLine(OutputStream out, String line) throws IOException {
        synchronized (out) {
            out.write((line + "\r").getBytes(StandardCharsets.UTF_8));
            out.flush();
        }
    }

    public static String stripAnsi(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        return ANSI_ESCAPE.matcher(text).replaceAll("");
    }

    private static String redactPassphrase(String text, String passphrase) {
        if (passphrase == null || passphrase.isEmpty() || text == null || text.isEmpty()) {
            return text;
        }
        return text.replace(passphrase, "********");
    }
}

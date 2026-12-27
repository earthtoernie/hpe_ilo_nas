package com.earthtoernie.ilo.ssh;

import com.earthtoernie.ilo.model.UnlockState;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/**
 * Pure-Java replacement for the legacy expect scripts, supporting both automatic
 * one-shot disk unlock and two-stage interactive unlock (pausing in a yellow
 * {@link UnlockState#PROMPTED_FOR_UNLOCK} state until the user clicks Unlock).
 */
public class VspAutomation {
    private static final String ILO_PROMPT = "/>hpiLO->";
    private static final int MAX_WINDOW_CHARS = 8192;
    private static final int MAX_UNLOCK_ATTEMPTS = 3;
    private static final long SILENT_PROMPT_PROBE_MS = 3500;
    private static final Pattern ANSI_ESCAPE = Pattern.compile(
            "\u001B\\[[0-9;?]*[ -/]*[@-~]|\u001B\\][^\u0007]*\u0007|\u001B[=()><]"
    );

    private final String unlockPromptPattern;
    private final String loginReadyPattern;
    private final boolean powerOnViaSsh;
    private final boolean pauseForUserUnlock;
    private final boolean probeSilentPromptOnAttach;
    private final VspListener listener;
    private final AtomicBoolean cancelled;

    private final LinkedBlockingQueue<StreamEvent> events = new LinkedBlockingQueue<>();
    private volatile OutputStream activeOut;
    private volatile boolean insideVsp;
    private volatile boolean awaitingPassphraseAtPrompt;
    private volatile String redactSecret = "";

    private sealed interface StreamEvent {
        record Chunk(String raw) implements StreamEvent {}
        record SubmitPassphrase(String passphrase) implements StreamEvent {}
        record ReadError(IOException error) implements StreamEvent {}
        record Eof() implements StreamEvent {}
    }

    public VspAutomation(
            String unlockPromptPattern,
            String loginReadyPattern,
            boolean powerOnViaSsh,
            VspListener listener,
            AtomicBoolean cancelled
    ) {
        this(unlockPromptPattern, loginReadyPattern, powerOnViaSsh, false, false, listener, cancelled);
    }

    public VspAutomation(
            String unlockPromptPattern,
            String loginReadyPattern,
            boolean powerOnViaSsh,
            boolean pauseForUserUnlock,
            boolean probeSilentPromptOnAttach,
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
        this.pauseForUserUnlock = pauseForUserUnlock;
        this.probeSilentPromptOnAttach = probeSilentPromptOnAttach;
        this.listener = listener != null ? listener : VspListener.noop();
        this.cancelled = cancelled != null ? cancelled : new AtomicBoolean(false);
    }

    public boolean isAwaitingPassphraseAtPrompt() {
        return awaitingPassphraseAtPrompt;
    }

    /**
     * Delivers the {@code dm_crypt} passphrase into a live VSP session that is currently
     * paused at {@link UnlockState#PROMPTED_FOR_UNLOCK} (or queues it for when the prompt arrives).
     */
    public void submitUnlockPassphrase(String passphrase) {
        if (passphrase != null && !passphrase.isEmpty()) {
            this.redactSecret = passphrase;
            events.offer(new StreamEvent.SubmitPassphrase(passphrase));
        }
    }

    /**
     * Runs the interactive VSP automation loop on the provided SSH channel streams.
     *
     * @return {@code true} if the login prompt was reached and VSP was detached cleanly.
     */
    public boolean run(InputStream in, OutputStream out, String dmCryptPassphrase) throws IOException {
        this.activeOut = out;
        String pendingPassphrase = pauseForUserUnlock ? null : dmCryptPassphrase;
        if (dmCryptPassphrase != null && !dmCryptPassphrase.isEmpty()) {
            this.redactSecret = dmCryptPassphrase;
        }

        boolean powerCommandSent = !powerOnViaSsh;
        boolean vspCommandSent = false;
        boolean silentProbeSent = false;
        boolean hostPromptSeen = false;
        long vspEnteredAtMs = 0L;
        int unlockAttempts = 0;

        StringBuilder rollingClean = new StringBuilder();
        int scanCursor = 0;

        listener.onStateChanged(UnlockState.ATTACHING_VSP, "Waiting for iLO CLI prompt (/>hpiLO->)...");

        Thread reader = Thread.ofVirtual().name("vsp-stream-reader").start(() -> {
            byte[] buf = new byte[1024];
            try {
                while (!cancelled.get()) {
                    int read = in.read(buf);
                    if (read == -1) {
                        events.offer(new StreamEvent.Eof());
                        return;
                    }
                    if (read > 0) {
                        events.offer(new StreamEvent.Chunk(new String(buf, 0, read, StandardCharsets.UTF_8)));
                    }
                }
            } catch (IOException e) {
                if (!cancelled.get()) {
                    events.offer(new StreamEvent.ReadError(e));
                }
            }
        });

        try {
            while (!cancelled.get()) {
                StreamEvent ev;
                try {
                    ev = events.poll(250, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }

                if (ev == null) {
                    // Check if we attached to an already-booted silent VSP prompt and should send a single Enter
                    // so the remote tty reprints 'unlock disk dm_crypt-0:' or 'login:'
                    if (probeSilentPromptOnAttach && vspCommandSent && !hostPromptSeen && !silentProbeSent
                            && vspEnteredAtMs > 0
                            && (System.currentTimeMillis() - vspEnteredAtMs) >= SILENT_PROMPT_PROBE_MS) {
                        silentProbeSent = true;
                        listener.onLog("VSP quiet after attach — sending Enter to refresh current console prompt...");
                        sendLine(out, "");
                    }
                    continue;
                }

                if (ev instanceof StreamEvent.Eof) {
                    break;
                }
                if (ev instanceof StreamEvent.ReadError err) {
                    throw err.error();
                }

                if (ev instanceof StreamEvent.SubmitPassphrase sub) {
                    pendingPassphrase = sub.passphrase();
                    if (awaitingPassphraseAtPrompt && insideVsp) {
                        unlockAttempts++;
                        if (unlockAttempts > MAX_UNLOCK_ATTEMPTS) {
                            listener.onLog("Unlock prompt appeared more than " + MAX_UNLOCK_ATTEMPTS + " times — aborting.");
                            listener.onStateChanged(UnlockState.FAILED, "Too many unlock attempts (check passphrase)");
                            detachVsp(out);
                            return false;
                        }
                        awaitingPassphraseAtPrompt = false;
                        listener.onStateChanged(UnlockState.SENDING_PASSPHRASE,
                                "Sending dm_crypt passphrase (attempt " + unlockAttempts + ")...");
                        listener.onLog("Sending dm_crypt passphrase to waiting VSP prompt (attempt " + unlockAttempts + ")");
                        sendLine(out, pendingPassphrase);
                        if (pauseForUserUnlock) {
                            // Clear after sending so a wrong password re-pauses instead of auto-looping
                            pendingPassphrase = null;
                        }
                        listener.onStateChanged(UnlockState.WAITING_LOGIN,
                                "Passphrase sent — waiting for '" + loginReadyPattern + "'...");
                    }
                    continue;
                }

                if (ev instanceof StreamEvent.Chunk chunk) {
                    String cleanChunk = stripAnsi(chunk.raw());
                    String displayChunk = redactPassphrase(cleanChunk, this.redactSecret);
                    if (!displayChunk.isEmpty()) {
                        listener.onConsoleText(displayChunk);
                    }

                    rollingClean.append(cleanChunk);
                    if (rollingClean.length() > MAX_WINDOW_CHARS) {
                        int drop = rollingClean.length() - MAX_WINDOW_CHARS;
                        rollingClean.delete(0, drop);
                        scanCursor = Math.max(0, scanCursor - drop);
                    }

                    // Process any prompts accumulated in unread window
                    boolean progress = true;
                    while (progress) {
                        progress = false;
                        String unread = rollingClean.substring(scanCursor);

                        if (!vspCommandSent) {
                            int iloIdx = unread.indexOf(ILO_PROMPT);
                            if (iloIdx >= 0) {
                                scanCursor += iloIdx + ILO_PROMPT.length();
                                progress = true;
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
                                    vspEnteredAtMs = System.currentTimeMillis();
                                }
                            }
                        } else {
                            int unlockIdx = unread.indexOf(unlockPromptPattern);
                            int loginIdx = unread.indexOf(loginReadyPattern);

                            if (loginIdx >= 0 && (unlockIdx < 0 || loginIdx < unlockIdx)) {
                                hostPromptSeen = true;
                                awaitingPassphraseAtPrompt = false;
                                scanCursor += loginIdx + loginReadyPattern.length();
                                listener.onStateChanged(UnlockState.DETACHING_VSP, "Login prompt detected — detaching VSP...");
                                listener.onLog("Login prompt '" + loginReadyPattern + "' detected — sending ESC ) to detach VSP");
                                detachVsp(out);
                                listener.onStateChanged(UnlockState.UNLOCKED, "NAS booted and reached login prompt.");
                                listener.onLog("NAS drive unlocked — OS reached login prompt.");
                                return true;
                            }

                            if (unlockIdx >= 0) {
                                hostPromptSeen = true;
                                scanCursor += unlockIdx + unlockPromptPattern.length();
                                progress = true;

                                if (pendingPassphrase == null || pendingPassphrase.isEmpty()) {
                                    if (pauseForUserUnlock) {
                                        awaitingPassphraseAtPrompt = true;
                                        listener.onLog("Unlock prompt '" + unlockPromptPattern
                                                + "' detected — waiting for user to click 'Unlock Drive'.");
                                        listener.onStateChanged(UnlockState.PROMPTED_FOR_UNLOCK,
                                                "Prompted: '" + unlockPromptPattern + "' — click Unlock Drive");
                                    } else {
                                        listener.onLog("Unlock prompt '" + unlockPromptPattern
                                                + "' detected, but no passphrase was provided.");
                                        listener.onStateChanged(UnlockState.FAILED,
                                                "Unlock prompt detected — enter dm_crypt passphrase");
                                        detachVsp(out);
                                        return false;
                                    }
                                } else {
                                    unlockAttempts++;
                                    if (unlockAttempts > MAX_UNLOCK_ATTEMPTS) {
                                        listener.onLog("Unlock prompt appeared more than " + MAX_UNLOCK_ATTEMPTS
                                                + " times — aborting to prevent lockout.");
                                        listener.onStateChanged(UnlockState.FAILED,
                                                "Too many unlock attempts (check passphrase)");
                                        detachVsp(out);
                                        return false;
                                    }
                                    awaitingPassphraseAtPrompt = false;
                                    listener.onStateChanged(UnlockState.SENDING_PASSPHRASE,
                                            "Sending dm_crypt passphrase (attempt " + unlockAttempts + ")...");
                                    listener.onLog("Unlock prompt detected — sending dm_crypt passphrase (attempt "
                                            + unlockAttempts + ")");
                                    sendLine(out, pendingPassphrase);
                                    listener.onStateChanged(UnlockState.WAITING_LOGIN,
                                            "Passphrase sent — waiting for '" + loginReadyPattern + "'...");
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            awaitingPassphraseAtPrompt = false;
            reader.interrupt();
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

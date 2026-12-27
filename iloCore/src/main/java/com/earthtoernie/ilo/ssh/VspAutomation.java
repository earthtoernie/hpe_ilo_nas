package com.earthtoernie.ilo.ssh;

import com.earthtoernie.ilo.model.UnlockState;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

/**
 * Drives an HPE iLO 5 SSH VSP ({@code COM1} / {@code ttyS0}) stream exclusively for the
 * <b>Initial Pre-Boot OS Boot Drive LUKS Unlock</b> (separate from any post-boot secondary
 * NAS data array unlock performed after SSH login to the booted OS).
 *
 * <p>Hardware-verified behaviors handled here:</p>
 * <ul>
 *   <li><b>Stale VSP lock recovery:</b> If {@code vsp} reports
 *       {@code Virtual Serial Port is currently in use by another session}, sends
 *       {@code stop /system1/oemHPE_vsp1} at {@code </>hpiLO->} and retries {@code vsp}.</li>
 *   <li><b>Modern &amp; legacy LUKS prompt matching:</b> Matches both {@code initramfs-tools}
 *       ({@code unlock disk dm_crypt-0:}) and {@code dracut}/{@code systemd-cryptsetup}
 *       ({@code Please enter passphrase for disk Samsung_SSD_870 (dm_crypt-0): (press TAB for no echo)}).</li>
 *   <li><b>Missed-prompt reattach probing:</b> When attaching after BIOS POST finished and {@code COM1}
 *       is quiet, sends a non-submitting {@code TAB} ({@code 0x09}) first—which causes
 *       {@code systemd-ask-password} to respond with {@code (no echo)} or {@code BEL (0x07)} without
 *       burning a LUKS retry—followed by an {@code Enter} check for {@code login:} before sending
 *       {@code Ctrl+U} + passphrase or alerting if {@code COM1} is completely unresponsive
 *       (e.g. missing {@code console=ttyS0,115200n8} in GRUB).</li>
 *   <li><b>Atomic {@code ESC (} detach:</b> Writes {@code "\u001B("} in a single packet with no delay
 *       or trailing CR so HPE iLO 5 {@code mpSSH} intercepts the chord cleanly instead of leaking
 *       {@code ESC} to GRUB or the host console.</li>
 * </ul>
 */
public class VspAutomation {
    private static final String ILO_PROMPT = "/>hpiLO->";
    private static final String VSP_ACTIVE_MARKER = "Virtual Serial Port Active";
    private static final String VSP_IN_USE_MARKER = "Virtual Serial Port is currently in use";
    private static final int MAX_WINDOW_CHARS = 8192;
    private static final int MAX_UNLOCK_ATTEMPTS = 3;
    private static final long DEFAULT_SILENT_ATTACH_CHECK_MS = 2200;
    private static final long DEFAULT_TAB_PROBE_WAIT_MS = 650;
    private static final long DEFAULT_POST_ENTER_WAIT_MS = 850;
    private static final long DEFAULT_OS_PROBE_INTERVAL_MS = 8000;

    private static final List<String> BUILTIN_UNLOCK_PATTERNS_LOWER = List.of(
            "unlock disk",
            "enter passphrase for disk",
            "enter passphrase for /",
            "passphrase for disk"
    );

    private static final Pattern ANSI_ESCAPE = Pattern.compile(
            "\u001B\\[[0-9;?]*[ -/]*[@-~]|\u001B\\][^\u0007]*\u0007|\u001B[=()><]"
    );

    private final String unlockPromptPattern;
    private final String loginReadyPattern;
    private final boolean powerOnViaSsh;
    private final boolean pauseForUserUnlock;
    private final boolean handleMissedPromptOnQuietAttach;
    private final BooleanSupplier osReadyProbe;
    private final long silentAttachCheckMs;
    private final long tabProbeWaitMs;
    private final long postEnterWaitMs;
    private final long osProbeIntervalMs;
    private final VspListener listener;
    private final AtomicBoolean cancelled;

    private final LinkedBlockingQueue<StreamEvent> events = new LinkedBlockingQueue<>();
    private volatile OutputStream activeOut;
    private volatile boolean insideVsp;
    private volatile boolean awaitingPassphraseAtPrompt;
    private volatile String redactSecret = "";

    private enum QuietProbeStage {
        NONE,
        TAB_SENT,
        ENTER_SENT,
        DONE
    }

    private sealed interface StreamEvent {
        record Chunk(String raw) implements StreamEvent {}
        record SubmitPassphrase(String passphrase) implements StreamEvent {}
        record OsSshDetectedOnline() implements StreamEvent {}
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
        this(unlockPromptPattern, loginReadyPattern, powerOnViaSsh, false, false, () -> false,
                DEFAULT_SILENT_ATTACH_CHECK_MS, DEFAULT_TAB_PROBE_WAIT_MS, DEFAULT_POST_ENTER_WAIT_MS,
                DEFAULT_OS_PROBE_INTERVAL_MS, listener, cancelled);
    }

    public VspAutomation(
            String unlockPromptPattern,
            String loginReadyPattern,
            boolean powerOnViaSsh,
            boolean pauseForUserUnlock,
            boolean handleMissedPromptOnQuietAttach,
            BooleanSupplier osReadyProbe,
            VspListener listener,
            AtomicBoolean cancelled
    ) {
        this(unlockPromptPattern, loginReadyPattern, powerOnViaSsh, pauseForUserUnlock, handleMissedPromptOnQuietAttach,
                osReadyProbe, DEFAULT_SILENT_ATTACH_CHECK_MS, DEFAULT_TAB_PROBE_WAIT_MS, DEFAULT_POST_ENTER_WAIT_MS,
                DEFAULT_OS_PROBE_INTERVAL_MS, listener, cancelled);
    }

    VspAutomation(
            String unlockPromptPattern,
            String loginReadyPattern,
            boolean powerOnViaSsh,
            boolean pauseForUserUnlock,
            boolean handleMissedPromptOnQuietAttach,
            BooleanSupplier osReadyProbe,
            long silentAttachCheckMs,
            long tabProbeWaitMs,
            long postEnterWaitMs,
            long osProbeIntervalMs,
            VspListener listener,
            AtomicBoolean cancelled
    ) {
        this.unlockPromptPattern = (unlockPromptPattern == null || unlockPromptPattern.isBlank())
                ? "Please enter passphrase for disk"
                : unlockPromptPattern;
        this.loginReadyPattern = (loginReadyPattern == null || loginReadyPattern.isBlank())
                ? "login:"
                : loginReadyPattern;
        this.powerOnViaSsh = powerOnViaSsh;
        this.pauseForUserUnlock = pauseForUserUnlock;
        this.handleMissedPromptOnQuietAttach = handleMissedPromptOnQuietAttach;
        this.osReadyProbe = osReadyProbe != null ? osReadyProbe : () -> false;
        this.silentAttachCheckMs = silentAttachCheckMs;
        this.tabProbeWaitMs = tabProbeWaitMs;
        this.postEnterWaitMs = postEnterWaitMs;
        this.osProbeIntervalMs = osProbeIntervalMs;
        this.listener = listener != null ? listener : VspListener.noop();
        this.cancelled = cancelled != null ? cancelled : new AtomicBoolean(false);
    }

    public boolean isAwaitingPassphraseAtPrompt() {
        return awaitingPassphraseAtPrompt;
    }

    public void submitUnlockPassphrase(String passphrase) {
        if (passphrase != null && !passphrase.isEmpty()) {
            this.redactSecret = passphrase;
            events.offer(new StreamEvent.SubmitPassphrase(passphrase));
        }
    }

    public boolean run(InputStream in, OutputStream out, String dmCryptPassphrase) throws IOException {
        this.activeOut = out;
        String pendingPassphrase = pauseForUserUnlock ? null : dmCryptPassphrase;
        if (dmCryptPassphrase != null && !dmCryptPassphrase.isEmpty()) {
            this.redactSecret = dmCryptPassphrase;
        }

        boolean powerCommandSent = !powerOnViaSsh;
        boolean vspStopRecoveryTried = false;
        boolean vspRequested = false;
        boolean vspStopPending = false;
        QuietProbeStage quietProbeStage = QuietProbeStage.NONE;
        boolean anyCom1ProbeResponse = false;
        boolean hostPromptSeen = false;
        boolean waitingForLoginAfterPassphrase = false;
        long lastHostActivityMs = 0L;
        long probeStageSentAtMs = 0L;
        long lastOsProbeAtMs = 0L;
        AtomicBoolean osProbeInFlight = new AtomicBoolean(false);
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
                    ev = events.poll(180, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }

                long now = System.currentTimeMillis();

                // Background probe of NAS OS SSH server when COM1 is quiet to detect OS boot completion
                if (insideVsp && (waitingForLoginAfterPassphrase || handleMissedPromptOnQuietAttach)
                        && (now - lastHostActivityMs) >= osProbeIntervalMs
                        && (now - lastOsProbeAtMs) >= osProbeIntervalMs
                        && osProbeInFlight.compareAndSet(false, true)) {
                    lastOsProbeAtMs = now;
                    Thread.ofVirtual().name("vsp-os-ssh-probe").start(() -> {
                        try {
                            if (!cancelled.get() && osReadyProbe.getAsBoolean()) {
                                events.offer(new StreamEvent.OsSshDetectedOnline());
                            }
                        } finally {
                            osProbeInFlight.set(false);
                        }
                    });
                }

                if (ev == null) {
                    if (handleMissedPromptOnQuietAttach && insideVsp && !hostPromptSeen
                            && quietProbeStage != QuietProbeStage.DONE && lastHostActivityMs > 0) {
                        if (quietProbeStage == QuietProbeStage.NONE
                                && (now - lastHostActivityMs) >= silentAttachCheckMs) {
                            // Stage 1: Send non-submitting TAB (0x09).
                            // systemd-ask-password responds with '(no echo)' or BEL (0x07) without wasting a LUKS attempt.
                            quietProbeStage = QuietProbeStage.TAB_SENT;
                            probeStageSentAtMs = now;
                            listener.onLog("VSP quiet after attach — sending TAB probe to check for active systemd-ask-password prompt...");
                            sendRawBytes(out, new byte[]{0x09});
                        } else if (quietProbeStage == QuietProbeStage.TAB_SENT
                                && (now - probeStageSentAtMs) >= tabProbeWaitMs) {
                            // Stage 2: No TAB response yet; send Enter to check if agetty echoes 'login:'
                            quietProbeStage = QuietProbeStage.ENTER_SENT;
                            probeStageSentAtMs = now;
                            sendLine(out, "");
                        } else if (quietProbeStage == QuietProbeStage.ENTER_SENT
                                && (now - probeStageSentAtMs) >= postEnterWaitMs) {
                            quietProbeStage = QuietProbeStage.DONE;
                            hostPromptSeen = true;

                            if (!anyCom1ProbeResponse) {
                                listener.onLog("Note: COM1 (ttyS0) returned 0 bytes to TAB/Enter probes. "
                                        + "If the OS LUKS prompt is visible on the monitor but ignores VSP input, "
                                        + "add 'console=tty0 console=ttyS0,115200n8' to GRUB_CMDLINE_LINUX in /etc/default/grub.");
                            }

                            if (pendingPassphrase != null && !pendingPassphrase.isEmpty()) {
                                unlockAttempts++;
                                awaitingPassphraseAtPrompt = false;
                                waitingForLoginAfterPassphrase = true;
                                listener.onStateChanged(UnlockState.SENDING_PASSPHRASE,
                                        "Sending initial OS LUKS passphrase over VSP...");
                                listener.onLog("No OS login/SSH yet — sending Ctrl+U + initial OS LUKS passphrase to waiting pre-boot console");
                                sendClearAndLine(out, pendingPassphrase);
                                listener.onStateChanged(UnlockState.WAITING_LOGIN,
                                        "Passphrase sent — waiting for '" + loginReadyPattern + "' or NAS OS SSH...");
                            } else if (pauseForUserUnlock) {
                                awaitingPassphraseAtPrompt = true;
                                listener.onLog("Pre-boot console ready (prompt landed before VSP attach) — click 'Unlock Boot LUKS'.");
                                listener.onStateChanged(UnlockState.PROMPTED_FOR_UNLOCK,
                                        "Pre-boot OS LUKS console ready — click 'Unlock Boot LUKS'");
                            }
                        }
                    }
                    continue;
                }

                if (ev instanceof StreamEvent.Eof) {
                    break;
                }
                if (ev instanceof StreamEvent.ReadError err) {
                    throw err.error();
                }

                if (ev instanceof StreamEvent.OsSshDetectedOnline) {
                    awaitingPassphraseAtPrompt = false;
                    listener.onStateChanged(UnlockState.DETACHING_VSP,
                            "NAS OS SSH server is online — detaching VSP...");
                    listener.onLog("NAS OS SSH server responded — initial OS boot LUKS unlock confirmed! Detaching VSP (ESC ().");
                    detachVsp(out);
                    listener.onStateChanged(UnlockState.UNLOCKED, "Initial OS boot drive unlocked and NAS SSH is online.");
                    return true;
                }

                if (ev instanceof StreamEvent.SubmitPassphrase sub) {
                    pendingPassphrase = sub.passphrase();
                    if (insideVsp && (awaitingPassphraseAtPrompt || quietProbeStage == QuietProbeStage.DONE)) {
                        unlockAttempts++;
                        if (unlockAttempts > MAX_UNLOCK_ATTEMPTS) {
                            listener.onLog("Unlock attempted more than " + MAX_UNLOCK_ATTEMPTS + " times — aborting.");
                            listener.onStateChanged(UnlockState.FAILED, "Too many unlock attempts (check passphrase)");
                            detachVsp(out);
                            return false;
                        }
                        awaitingPassphraseAtPrompt = false;
                        waitingForLoginAfterPassphrase = true;
                        listener.onStateChanged(UnlockState.SENDING_PASSPHRASE,
                                "Sending initial OS LUKS passphrase (attempt " + unlockAttempts + ")...");
                        listener.onLog("Sending initial OS LUKS passphrase over VSP (attempt " + unlockAttempts + ")");
                        sendClearAndLine(out, pendingPassphrase);
                        if (pauseForUserUnlock) {
                            pendingPassphrase = null;
                        }
                        listener.onStateChanged(UnlockState.WAITING_LOGIN,
                                "Passphrase sent — waiting for '" + loginReadyPattern + "' or NAS OS SSH...");
                    }
                    continue;
                }

                if (ev instanceof StreamEvent.Chunk chunk) {
                    String raw = chunk.raw();
                    boolean sawBel = raw.indexOf('\u0007') >= 0;
                    String cleanChunk = stripAnsi(raw);
                    String displayChunk = redactPassphrase(cleanChunk, this.redactSecret);
                    if (!displayChunk.isEmpty()) {
                        listener.onConsoleText(displayChunk);
                    }

                    if (insideVsp && quietProbeStage != QuietProbeStage.NONE && (!cleanChunk.isEmpty() || sawBel)) {
                        anyCom1ProbeResponse = true;
                    }
                    if (insideVsp && !cleanChunk.strip().isEmpty() && !isIloVspBannerText(cleanChunk)) {
                        lastHostActivityMs = now;
                    }

                    rollingClean.append(cleanChunk);
                    if (rollingClean.length() > MAX_WINDOW_CHARS) {
                        int drop = rollingClean.length() - MAX_WINDOW_CHARS;
                        rollingClean.delete(0, drop);
                        scanCursor = Math.max(0, scanCursor - drop);
                    }

                    // If our TAB probe elicited '(no echo)' or BEL (0x07) from systemd-ask-password,
                    // we have positive confirmation that systemd-ask-password is active on ttyS0!
                    if (insideVsp && quietProbeStage == QuietProbeStage.TAB_SENT && !hostPromptSeen
                            && (cleanChunk.toLowerCase(Locale.ROOT).contains("(no echo)") || sawBel)) {
                        quietProbeStage = QuietProbeStage.DONE;
                        hostPromptSeen = true;
                        listener.onLog("Detected active systemd-ask-password prompt on COM1 via TAB response!");
                        if (pendingPassphrase != null && !pendingPassphrase.isEmpty()) {
                            unlockAttempts++;
                            awaitingPassphraseAtPrompt = false;
                            waitingForLoginAfterPassphrase = true;
                            listener.onStateChanged(UnlockState.SENDING_PASSPHRASE,
                                    "Sending initial OS LUKS passphrase...");
                            sendClearAndLine(out, pendingPassphrase);
                            listener.onStateChanged(UnlockState.WAITING_LOGIN,
                                    "Passphrase sent — waiting for '" + loginReadyPattern + "' or NAS OS SSH...");
                        } else if (pauseForUserUnlock) {
                            awaitingPassphraseAtPrompt = true;
                            listener.onStateChanged(UnlockState.PROMPTED_FOR_UNLOCK,
                                    "Active OS LUKS prompt confirmed on VSP — click 'Unlock Boot LUKS'");
                        }
                        continue;
                    }

                    boolean progress = true;
                    while (progress) {
                        progress = false;
                        String unread = rollingClean.substring(scanCursor);

                        if (!insideVsp) {
                            // Check if 'vsp' reported that another stale session holds the VSP lock
                            int inUseIdx = unread.indexOf(VSP_IN_USE_MARKER);
                            if (vspRequested && inUseIdx >= 0) {
                                int promptAfterInUse = unread.indexOf(ILO_PROMPT, inUseIdx);
                                if (promptAfterInUse >= 0) {
                                    scanCursor += promptAfterInUse + ILO_PROMPT.length();
                                    progress = true;
                                    vspRequested = false;
                                    if (!vspStopRecoveryTried) {
                                        vspStopRecoveryTried = true;
                                        vspStopPending = true;
                                        listener.onLog("VSP is locked by a previous session — sending 'stop /system1/oemHPE_vsp1' to reclaim...");
                                        sendLine(out, "stop /system1/oemHPE_vsp1");
                                        continue;
                                    } else {
                                        listener.onStateChanged(UnlockState.FAILED, "VSP is in use by another session.");
                                        return false;
                                    }
                                }
                            }

                            // Check if 'vsp' succeeded (Virtual Serial Port Active, or direct host stream in unit tests)
                            if (vspRequested) {
                                int activeIdx = unread.indexOf(VSP_ACTIVE_MARKER);
                                if (activeIdx >= 0 || findUnlockPrompt(unread) != null
                                        || indexOfIgnoreCase(unread, loginReadyPattern) >= 0) {
                                    insideVsp = true;
                                    vspRequested = false;
                                    lastHostActivityMs = now;
                                    if (activeIdx >= 0) {
                                        int bannerEnd = unread.indexOf("CLI Session.");
                                        if (bannerEnd >= 0) {
                                            scanCursor += bannerEnd + "CLI Session.".length();
                                        } else {
                                            scanCursor += activeIdx + VSP_ACTIVE_MARKER.length();
                                        }
                                    }
                                    progress = true;
                                    continue;
                                }
                            }

                            int iloIdx = unread.indexOf(ILO_PROMPT);
                            if (!vspRequested && iloIdx >= 0) {
                                scanCursor += iloIdx + ILO_PROMPT.length();
                                progress = true;
                                if (vspStopPending) {
                                    vspStopPending = false;
                                    listener.onLog("Stale VSP lock cleared — re-sending 'vsp'");
                                    sendLine(out, "vsp");
                                    vspRequested = true;
                                } else if (!powerCommandSent) {
                                    listener.onStateChanged(UnlockState.POWERING_ON, "Sending 'power on' at iLO prompt...");
                                    listener.onLog("iLO prompt detected — sending 'power on'");
                                    sendLine(out, "power on");
                                    powerCommandSent = true;
                                } else {
                                    listener.onStateChanged(UnlockState.WAITING_UNLOCK_PROMPT, "Attaching to VSP console...");
                                    listener.onLog("iLO prompt detected — sending 'vsp'");
                                    sendLine(out, "vsp");
                                    vspRequested = true;
                                }
                            }
                        } else {
                            PromptMatch unlockMatch = findUnlockPrompt(unread);
                            int loginIdx = indexOfIgnoreCase(unread, loginReadyPattern);

                            if (loginIdx >= 0 && (unlockMatch == null || loginIdx < unlockMatch.index())) {
                                hostPromptSeen = true;
                                awaitingPassphraseAtPrompt = false;
                                scanCursor += loginIdx + loginReadyPattern.length();
                                listener.onStateChanged(UnlockState.DETACHING_VSP, "OS login prompt detected — detaching VSP...");
                                listener.onLog("OS login prompt '" + loginReadyPattern + "' detected — sending atomic ESC ( to detach VSP");
                                detachVsp(out);
                                listener.onStateChanged(UnlockState.UNLOCKED, "Initial OS boot LUKS unlocked (reached login:).");
                                listener.onLog("Initial OS boot drive unlocked — OS reached login prompt.");
                                return true;
                            }

                            if (unlockMatch != null) {
                                hostPromptSeen = true;
                                quietProbeStage = QuietProbeStage.DONE;
                                scanCursor += unlockMatch.endIndex();
                                progress = true;

                                if (pendingPassphrase == null || pendingPassphrase.isEmpty()) {
                                    if (pauseForUserUnlock) {
                                        awaitingPassphraseAtPrompt = true;
                                        listener.onLog("Initial OS LUKS prompt ('" + unlockMatch.matchedText()
                                                + "') detected — waiting for user to click 'Unlock Boot LUKS'.");
                                        listener.onStateChanged(UnlockState.PROMPTED_FOR_UNLOCK,
                                                "Prompted for initial OS LUKS passphrase — click 'Unlock Boot LUKS'");
                                    } else {
                                        listener.onLog("Unlock prompt detected, but no passphrase was provided.");
                                        listener.onStateChanged(UnlockState.FAILED,
                                                "Unlock prompt detected — enter OS boot LUKS passphrase");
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
                                    waitingForLoginAfterPassphrase = true;
                                    listener.onStateChanged(UnlockState.SENDING_PASSPHRASE,
                                            "Sending initial OS LUKS passphrase (attempt " + unlockAttempts + ")...");
                                    listener.onLog("Initial OS LUKS prompt ('" + unlockMatch.matchedText()
                                            + "') detected — sending passphrase (attempt " + unlockAttempts + ")");
                                    sendLine(out, pendingPassphrase);
                                    listener.onStateChanged(UnlockState.WAITING_LOGIN,
                                            "Passphrase sent — waiting for '" + loginReadyPattern + "' or NAS OS SSH...");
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

    private record PromptMatch(int index, int endIndex, String matchedText) {}

    private PromptMatch findUnlockPrompt(String unread) {
        PromptMatch best = null;
        int customIdx = indexOfIgnoreCase(unread, unlockPromptPattern);
        if (customIdx >= 0) {
            best = new PromptMatch(customIdx, customIdx + unlockPromptPattern.length(),
                    unread.substring(customIdx, customIdx + unlockPromptPattern.length()));
        }
        String lower = unread.toLowerCase(Locale.ROOT);
        for (String builtin : BUILTIN_UNLOCK_PATTERNS_LOWER) {
            int idx = lower.indexOf(builtin);
            if (idx >= 0) {
                int colon = unread.indexOf(':', idx + builtin.length());
                int newline = unread.indexOf('\n', idx + builtin.length());
                int end = (colon >= 0 && (newline < 0 || colon < newline))
                        ? colon + 1
                        : idx + builtin.length();
                if (best == null || idx < best.index()) {
                    best = new PromptMatch(idx, end, unread.substring(idx, end));
                }
            }
        }
        return best;
    }

    private static int indexOfIgnoreCase(String haystack, String needle) {
        if (needle == null || needle.isEmpty()) {
            return -1;
        }
        return haystack.toLowerCase(Locale.ROOT).indexOf(needle.toLowerCase(Locale.ROOT));
    }

    private static boolean isIloVspBannerText(String chunk) {
        return chunk.contains(VSP_ACTIVE_MARKER)
                || chunk.contains("Starting virtual serial port")
                || chunk.contains("return to the CLI Session")
                || chunk.trim().equals("vsp");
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

    public void forceSendPassphraseNow(String passphrase) throws IOException {
        OutputStream out = this.activeOut;
        if (out != null && passphrase != null && !passphrase.isEmpty()) {
            this.redactSecret = passphrase;
            sendClearAndLine(out, passphrase);
        }
    }

    private void detachVsp(OutputStream out) {
        try {
            synchronized (out) {
                // Must be sent atomically as "\u001B(" with no delay or trailing CR so HPE iLO 5 mpSSH
                // intercepts the VSP exit chord instead of forwarding ESC to GRUB/host.
                out.write("\u001B(".getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
            insideVsp = false;
        } catch (IOException ignored) {
        }
    }

    private static void sendRawBytes(OutputStream out, byte[] bytes) throws IOException {
        synchronized (out) {
            out.write(bytes);
            out.flush();
        }
    }

    private static void sendClearAndLine(OutputStream out, String line) throws IOException {
        synchronized (out) {
            out.write(0x15); // Ctrl+U clears any partial line buffer
            out.write((line + "\r").getBytes(StandardCharsets.UTF_8));
            out.flush();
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

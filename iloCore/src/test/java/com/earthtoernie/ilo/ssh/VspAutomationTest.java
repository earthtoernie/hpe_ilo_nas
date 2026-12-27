package com.earthtoernie.ilo.ssh;

import com.earthtoernie.ilo.model.UnlockState;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class VspAutomationTest {

    @Test
    void unlocksSamsungSystemdPromptAndDetachesAtomicallyWithRedaction() throws Exception {
        PipedOutputStream serverToClient = new PipedOutputStream();
        PipedInputStream clientIn = new PipedInputStream(serverToClient, 8192);

        PipedOutputStream clientOut = new PipedOutputStream();
        PipedInputStream serverFromClient = new PipedInputStream(clientOut, 8192);

        String secretPass = "SuperSecretLuksPass!99";
        StringBuilder consoleCapture = new StringBuilder();
        List<UnlockState> states = Collections.synchronizedList(new ArrayList<>());

        VspListener listener = new VspListener() {
            @Override public void onStateChanged(UnlockState state, String detail) { states.add(state); }
            @Override public void onConsoleText(String text) { consoleCapture.append(text); }
            @Override public void onLog(String message) {}
        };

        VspAutomation automation = new VspAutomation(
                "unlock disk dm_crypt-0:",
                "login:",
                false,
                listener,
                new AtomicBoolean(false)
        );

        ByteArrayOutputStream sentByClient = new ByteArrayOutputStream();
        try (ExecutorService exec = Executors.newFixedThreadPool(2)) {
            Future<Boolean> clientFuture = exec.submit(() -> automation.run(clientIn, clientOut, secretPass));

            Future<?> serverFuture = exec.submit(() -> {
                try {
                    serverToClient.write("User:Administrator logged-in to ILO\r\n</>hpiLO-> ".getBytes(StandardCharsets.UTF_8));
                    serverToClient.flush();

                    assertEquals("vsp", readUntil(serverFromClient, '\r', sentByClient).trim());

                    serverToClient.write(("Virtual Serial Port Active: COM1\r\n"
                            + "Press 'ESC (' to return to the CLI Session.\r\n"
                            + "Please enter passphrase for disk Samsung_SSD_870 (dm_crypt-0): (press TAB for no echo) ")
                            .getBytes(StandardCharsets.UTF_8));
                    serverToClient.flush();

                    assertEquals(secretPass, readUntil(serverFromClient, '\r', sentByClient).trim());

                    serverToClient.write((secretPass + "\r\ncryptsetup: set up successfully\r\nnas login: ").getBytes(StandardCharsets.UTF_8));
                    serverToClient.flush();

                    // Atomic ESC ( without trailing CR
                    String detach = readExactChars(serverFromClient, 2, sentByClient);
                    assertEquals("\u001B(", detach);

                    serverToClient.close();
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });

            serverFuture.get(5, TimeUnit.SECONDS);
            assertTrue(clientFuture.get(5, TimeUnit.SECONDS));
            assertTrue(states.contains(UnlockState.SENDING_PASSPHRASE));
            assertEquals(UnlockState.UNLOCKED, states.getLast());
            assertFalse(consoleCapture.toString().contains(secretPass), "Passphrase must never leak into console text");
            assertTrue(consoleCapture.toString().contains("********"));
        }
    }

    @Test
    void reclaimsStaleVspLockAndDetectsMissedPromptViaTabProbe() throws Exception {
        PipedOutputStream serverToClient = new PipedOutputStream();
        PipedInputStream clientIn = new PipedInputStream(serverToClient, 8192);
        PipedOutputStream clientOut = new PipedOutputStream();
        PipedInputStream serverFromClient = new PipedInputStream(clientOut, 8192);

        AtomicBoolean osSshOnline = new AtomicBoolean(false);
        List<UnlockState> states = Collections.synchronizedList(new ArrayList<>());

        VspAutomation automation = new VspAutomation(
                "unlock disk dm_crypt-0:",
                "login:",
                false,
                false,
                true,
                osSshOnline::get,
                200,
                200,
                200,
                180,
                new VspListener() {
                    @Override public void onStateChanged(UnlockState state, String detail) { states.add(state); }
                    @Override public void onConsoleText(String text) {}
                    @Override public void onLog(String message) {}
                },
                new AtomicBoolean(false)
        );

        ByteArrayOutputStream sent = new ByteArrayOutputStream();
        try (ExecutorService exec = Executors.newFixedThreadPool(2)) {
            Future<Boolean> clientFuture = exec.submit(() -> automation.run(clientIn, clientOut, "MissedPromptPass!"));

            Future<?> serverFuture = exec.submit(() -> {
                try {
                    // 1. First 'vsp' attempt returns "in use by another session"
                    serverToClient.write("</>hpiLO-> ".getBytes(StandardCharsets.UTF_8));
                    serverToClient.flush();
                    assertEquals("vsp", readUntil(serverFromClient, '\r', sent).trim());

                    serverToClient.write(("status=2\r\nVirtual Serial Port is currently in use by another session.\r\n</>hpiLO-> ")
                            .getBytes(StandardCharsets.UTF_8));
                    serverToClient.flush();

                    // 2. Expect 'stop /system1/oemHPE_vsp1' followed by 'vsp' retry
                    assertEquals("stop /system1/oemHPE_vsp1", readUntil(serverFromClient, '\r', sent).trim());
                    serverToClient.write("status=0\r\nCOMMAND COMPLETED\r\n</>hpiLO-> ".getBytes(StandardCharsets.UTF_8));
                    serverToClient.flush();

                    assertEquals("vsp", readUntil(serverFromClient, '\r', sent).trim());
                    serverToClient.write(("Virtual Serial Port Active: COM1\r\n"
                            + "Starting virtual serial port.\r\n"
                            + "Press 'ESC (' to return to the CLI Session.\r\n")
                            .getBytes(StandardCharsets.UTF_8));
                    serverToClient.flush();

                    // 3. Quiet VSP sends TAB (0x09) probe; systemd-ask-password replies "(no echo) "
                    String tab = readExactChars(serverFromClient, 1, sent);
                    assertEquals("\t", tab);
                    serverToClient.write("\u0008 \u0008(no echo) ".getBytes(StandardCharsets.UTF_8));
                    serverToClient.flush();

                    // 4. Expect immediate Ctrl+U + passphrase!
                    String passSent = readUntil(serverFromClient, '\r', sent);
                    assertEquals("\u0015MissedPromptPass!", passSent);

                    // 5. Simulate NAS OS sshd coming online
                    osSshOnline.set(true);
                    assertEquals("\u001B(", readExactChars(serverFromClient, 2, sent));
                    serverToClient.close();
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });

            serverFuture.get(5, TimeUnit.SECONDS);
            assertTrue(clientFuture.get(5, TimeUnit.SECONDS));
            assertEquals(UnlockState.UNLOCKED, states.getLast());
        }
    }

    @Test
    void pausesInYellowPromptedStateUntilUserClicksUnlock() throws Exception {
        PipedOutputStream serverToClient = new PipedOutputStream();
        PipedInputStream clientIn = new PipedInputStream(serverToClient, 8192);
        PipedOutputStream clientOut = new PipedOutputStream();
        PipedInputStream serverFromClient = new PipedInputStream(clientOut, 8192);

        CountDownLatch promptedLatch = new CountDownLatch(1);
        List<UnlockState> states = Collections.synchronizedList(new ArrayList<>());

        VspListener listener = new VspListener() {
            @Override
            public void onStateChanged(UnlockState state, String detail) {
                states.add(state);
                if (state == UnlockState.PROMPTED_FOR_UNLOCK) {
                    promptedLatch.countDown();
                }
            }

            @Override public void onConsoleText(String text) {}
            @Override public void onLog(String message) {}
        };

        VspAutomation automation = new VspAutomation(
                "unlock disk dm_crypt-0:",
                "login:",
                false,
                true,
                false,
                () -> false,
                listener,
                new AtomicBoolean(false)
        );

        ByteArrayOutputStream sent = new ByteArrayOutputStream();
        try (ExecutorService exec = Executors.newFixedThreadPool(2)) {
            Future<Boolean> clientFuture = exec.submit(() -> automation.run(clientIn, clientOut, null));

            Future<?> serverFuture = exec.submit(() -> {
                try {
                    serverToClient.write("</>hpiLO-> ".getBytes(StandardCharsets.UTF_8));
                    serverToClient.flush();
                    assertEquals("vsp", readUntil(serverFromClient, '\r', sent).trim());

                    serverToClient.write("Virtual Serial Port Active: COM1\r\nPlease enter passphrase for disk Samsung: ".getBytes(StandardCharsets.UTF_8));
                    serverToClient.flush();

                    assertTrue(promptedLatch.await(3, TimeUnit.SECONDS));
                    assertTrue(automation.isAwaitingPassphraseAtPrompt());
                    assertEquals(0, serverFromClient.available());

                    automation.submitUnlockPassphrase("InteractiveButtonPass!");
                    assertEquals("\u0015InteractiveButtonPass!", readUntil(serverFromClient, '\r', sent));

                    serverToClient.write("cryptsetup: unlocked!\r\nnas login: ".getBytes(StandardCharsets.UTF_8));
                    serverToClient.flush();

                    assertEquals("\u001B(", readExactChars(serverFromClient, 2, sent));
                    serverToClient.close();
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });

            serverFuture.get(5, TimeUnit.SECONDS);
            assertTrue(clientFuture.get(5, TimeUnit.SECONDS));
            assertTrue(states.contains(UnlockState.PROMPTED_FOR_UNLOCK));
            assertEquals(UnlockState.UNLOCKED, states.getLast());
        }
    }

    @Test
    void sendsPowerOnFirstWhenPowerOnViaSshEnabled() throws Exception {
        PipedOutputStream serverToClient = new PipedOutputStream();
        PipedInputStream clientIn = new PipedInputStream(serverToClient, 8192);
        PipedOutputStream clientOut = new PipedOutputStream();
        PipedInputStream serverFromClient = new PipedInputStream(clientOut, 8192);

        VspAutomation automation = new VspAutomation(
                "unlock disk dm_crypt-0:", "login:", true, VspListener.noop(), new AtomicBoolean(false));

        ByteArrayOutputStream sent = new ByteArrayOutputStream();
        try (ExecutorService exec = Executors.newFixedThreadPool(2)) {
            Future<Boolean> clientFuture = exec.submit(() -> automation.run(clientIn, clientOut, "pass"));
            Future<?> serverFuture = exec.submit(() -> {
                try {
                    serverToClient.write("</>hpiLO-> ".getBytes(StandardCharsets.UTF_8));
                    serverToClient.flush();
                    assertEquals("power on", readUntil(serverFromClient, '\r', sent).trim());

                    serverToClient.write("Server powering on...\r\n</>hpiLO-> ".getBytes(StandardCharsets.UTF_8));
                    serverToClient.flush();
                    assertEquals("vsp", readUntil(serverFromClient, '\r', sent).trim());

                    serverToClient.write("Virtual Serial Port Active: COM1\r\nnas login: ".getBytes(StandardCharsets.UTF_8));
                    serverToClient.flush();
                    assertEquals("\u001B(", readExactChars(serverFromClient, 2, sent));
                    serverToClient.close();
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });

            serverFuture.get(5, TimeUnit.SECONDS);
            assertTrue(clientFuture.get(5, TimeUnit.SECONDS));
        }
    }

    private static String readUntil(PipedInputStream in, char sentinel, ByteArrayOutputStream mirror) throws Exception {
        StringBuilder sb = new StringBuilder();
        int b;
        while ((b = in.read()) != -1) {
            mirror.write(b);
            if (b == sentinel) {
                break;
            }
            sb.append((char) b);
        }
        return sb.toString();
    }

    private static String readExactChars(PipedInputStream in, int count, ByteArrayOutputStream mirror) throws Exception {
        StringBuilder sb = new StringBuilder(count);
        for (int i = 0; i < count; i++) {
            int b = in.read();
            assertNotEquals(-1, b, "Unexpected EOF waiting for byte " + i);
            mirror.write(b);
            sb.append((char) b);
        }
        return sb.toString();
    }
}

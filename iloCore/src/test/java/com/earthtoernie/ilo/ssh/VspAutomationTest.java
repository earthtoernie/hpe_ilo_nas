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
    void unlocksDiskAndDetachesCleanlyWithRedaction() throws Exception {
        PipedOutputStream serverToClient = new PipedOutputStream();
        PipedInputStream clientIn = new PipedInputStream(serverToClient, 8192);

        PipedOutputStream clientOut = new PipedOutputStream();
        PipedInputStream serverFromClient = new PipedInputStream(clientOut, 8192);

        String secretPass = "SuperSecretLuksPass!99";
        StringBuilder consoleCapture = new StringBuilder();
        List<UnlockState> states = Collections.synchronizedList(new ArrayList<>());

        VspListener listener = new VspListener() {
            @Override
            public void onStateChanged(UnlockState state, String detail) {
                states.add(state);
            }

            @Override
            public void onConsoleText(String text) {
                consoleCapture.append(text);
            }

            @Override
            public void onLog(String message) {}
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

                    String cmd1 = readUntil(serverFromClient, '\r', sentByClient);
                    assertEquals("vsp", cmd1.trim());

                    serverToClient.write("Virtual Serial Port Active\r\n\u001B[32mBooting Linux...\u001B[0m\r\nunlock disk dm_crypt-0: ".getBytes(StandardCharsets.UTF_8));
                    serverToClient.flush();

                    String passLine = readUntil(serverFromClient, '\r', sentByClient);
                    assertEquals(secretPass, passLine.trim());

                    serverToClient.write((secretPass + "\r\ncryptsetup: dm_crypt-0 set up successfully\r\nnas login: ").getBytes(StandardCharsets.UTF_8));
                    serverToClient.flush();

                    String detach = readUntil(serverFromClient, '\r', sentByClient);
                    assertTrue(detach.contains("\u001B)"), "Expected ESC ) detach sequence, got: " + detach);

                    serverToClient.close();
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });

            serverFuture.get(5, TimeUnit.SECONDS);
            boolean ok = clientFuture.get(5, TimeUnit.SECONDS);

            assertTrue(ok);
            assertTrue(states.contains(UnlockState.SENDING_PASSPHRASE));
            assertEquals(UnlockState.UNLOCKED, states.getLast());
            assertFalse(consoleCapture.toString().contains(secretPass), "Passphrase must never leak into console text");
            assertTrue(consoleCapture.toString().contains("********"));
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

            @Override
            public void onConsoleText(String text) {}

            @Override
            public void onLog(String message) {}
        };

        VspAutomation automation = new VspAutomation(
                "unlock disk dm_crypt-0:",
                "login:",
                false,
                true,
                false,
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

                    serverToClient.write("Linux initramfs...\r\nPlease unlock disk dm_crypt-0: ".getBytes(StandardCharsets.UTF_8));
                    serverToClient.flush();

                    // Wait for VspAutomation to enter yellow PROMPTED_FOR_UNLOCK state
                    assertTrue(promptedLatch.await(3, TimeUnit.SECONDS));
                    assertTrue(automation.isAwaitingPassphraseAtPrompt());
                    assertEquals(0, serverFromClient.available(), "Must not send passphrase before user clicks Unlock");

                    // Simulate user clicking 'Unlock Drive' button
                    automation.submitUnlockPassphrase("InteractiveButtonPass!");
                    assertEquals("InteractiveButtonPass!", readUntil(serverFromClient, '\r', sent).trim());

                    serverToClient.write("cryptsetup: unlocked!\r\nnas login: ".getBytes(StandardCharsets.UTF_8));
                    serverToClient.flush();

                    assertTrue(readUntil(serverFromClient, '\r', sent).contains("\u001B)"));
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

                    serverToClient.write("nas login: ".getBytes(StandardCharsets.UTF_8));
                    serverToClient.flush();
                    assertTrue(readUntil(serverFromClient, '\r', sent).contains("\u001B)"));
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
}

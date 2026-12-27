package com.earthtoernie.ilo.ssh;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class NasSshSessionTest {

    @Test
    void probesSshBannerAndSanitizesTerminalOutput() throws Exception {
        NasSshSession session = new NasSshSession();

        try (ServerSocket fakeSshd = new ServerSocket(0, 2, InetAddress.getLoopbackAddress())) {
            int port = fakeSshd.getLocalPort();
            Thread server = Thread.ofVirtual().start(() -> {
                try (Socket client = fakeSshd.accept()) {
                    client.getOutputStream().write("SSH-2.0-OpenSSH_9.6p1 Ubuntu\r\n".getBytes(StandardCharsets.US_ASCII));
                    client.getOutputStream().flush();
                } catch (Exception ignored) {
                }
            });

            assertTrue(session.probeSshBanner("127.0.0.1", port, 1500));
            server.join(2000);
        }

        // Closed port returns false
        int closedPort;
        try (ServerSocket tmp = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closedPort = tmp.getLocalPort();
        }
        assertFalse(session.probeSshBanner("127.0.0.1", closedPort, 500));

        // Verify ANSI / bracketed paste stripping
        String raw = "\u001B[?2004h\u001B[01;32madministrator@nas\u001B[00m:\u001B[01;34m~\u001B[00m$ ls\r\nfile.txt\r\n";
        assertEquals("administrator@nas:~$ ls\nfile.txt\n", NasSshSession.sanitizeTerminalText(raw));
    }
}

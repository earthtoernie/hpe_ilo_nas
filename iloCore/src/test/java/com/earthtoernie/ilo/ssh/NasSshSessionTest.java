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

    @Test
    void stripsUbuntuSystemdOsc3008StSequencesEvenAcrossSplitPacketBoundaries() {
        String ubuntu2604Stream =
                "Last login: Sun Dec 27 21:04:10 2026 from 192.0.2.10\r\n"
                + "\u001B]3008;start=00000000-0000-4000-8000-000000000001;type=shell;machineid=00000000000000000000000000000000;user=administrator;hostname=nas;bootid=00000000-0000-4000-8000-000000000000;pid=2732;cwd=/home/administrator\u001B\\"
                + "administrator@nas:~$ ls\r\n"
                + "\u001B]3008;start=00000000-0000-4000-8000-000000000002;type=command;machineid=00000000000000000000000000000000;user=administrator;hostname=nas;bootid=00000000-0000-4000-8000-000000000000;pid=2732;cwd=/home/administrator\u001B\\"
                + "_smb.conf               mountme_nasdrive.sh  rsync_ubuntu_stuff.sh    unmountme_nasdrive.sh\r\n"
                + "mountme_backupdrive.sh  rsync_stuff.sh       rsync_windows_backup.sh\r\n"
                + "\u001B]3008;end=00000000-0000-4000-8000-000000000002;exit=success\u001B\\"
                + "\u001B]3008;start=00000000-0000-4000-8000-000000000001;type=shell;machineid=00000000000000000000000000000000;user=administrator;hostname=nas;bootid=00000000-0000-4000-8000-000000000000;pid=2732;cwd=/home/administrator\u001B\\"
                + "administrator@nas:~$ ";

        String expected =
                "Last login: Sun Dec 27 21:04:10 2026 from 192.0.2.10\n"
                + "administrator@nas:~$ ls\n"
                + "_smb.conf               mountme_nasdrive.sh  rsync_ubuntu_stuff.sh    unmountme_nasdrive.sh\n"
                + "mountme_backupdrive.sh  rsync_stuff.sh       rsync_windows_backup.sh\n"
                + "administrator@nas:~$ ";

        // 1. Whole-chunk sanitization
        assertEquals(expected, NasSshSession.sanitizeTerminalText(ubuntu2604Stream));

        // 2. Byte-by-byte streaming (splits every ESC, ']', '3008', and final 'ESC \' across reads!)
        byte[] utf8 = ubuntu2604Stream.getBytes(StandardCharsets.UTF_8);
        AnsiStreamSanitizer byteByByte = new AnsiStreamSanitizer();
        StringBuilder rebuilt1 = new StringBuilder();
        for (int i = 0; i < utf8.length; i++) {
            rebuilt1.append(byteByByte.acceptBytes(utf8, i, 1));
        }
        assertEquals(expected, rebuilt1.toString());

        // 3. Odd 7-byte chunks with multi-byte UTF-8 characters ("…")
        byte[] utf8WithEllipsis = (ubuntu2604Stream + "status…ok\r\n").getBytes(StandardCharsets.UTF_8);
        AnsiStreamSanitizer chunked = new AnsiStreamSanitizer();
        StringBuilder rebuilt7 = new StringBuilder();
        for (int pos = 0; pos < utf8WithEllipsis.length; pos += 7) {
            int n = Math.min(7, utf8WithEllipsis.length - pos);
            rebuilt7.append(chunked.acceptBytes(utf8WithEllipsis, pos, n));
        }
        assertEquals(expected + "status…ok\n", rebuilt7.toString());

        // 4. Bare '\r' progress updates (e.g. rsync --info=progress2) split onto separate lines instead of gluing together
        String progress = "10% 50MB/s\r50% 80MB/s\r100% done\r\n";
        assertEquals("10% 50MB/s\n50% 80MB/s\n100% done\n", NasSshSession.sanitizeTerminalText(progress));
    }
}

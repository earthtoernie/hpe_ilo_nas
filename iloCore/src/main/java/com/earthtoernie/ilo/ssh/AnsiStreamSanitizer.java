package com.earthtoernie.ilo.ssh;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * Stateful UTF-8 and ECMA-48 / VT100 / xterm terminal stream sanitizer for JavaFX text views.
 *
 * <p>Handles control sequences even when split across arbitrary TCP {@code InputStream.read()}
 * chunk boundaries, including:</p>
 * <ul>
 *   <li>CSI sequences ({@code ESC [ ... final} and 8-bit {@code 0x9B})</li>
 *   <li>OSC sequences terminated by {@code BEL} ({@code 0x07}), 7-bit {@code ST} ({@code ESC \}),
 *       or 8-bit {@code ST} ({@code 0x9C}) — notably Ubuntu 26.04 / systemd v258+
 *       {@code OSC 3008} shell/command context sequences
 *       ({@code ESC ] 3008 ; start=... ESC \})</li>
 *   <li>DCS / SOS / PM / APC control strings ({@code ESC P}, {@code ESC X}, {@code ESC ^},
 *       {@code ESC _}) terminated by {@code ST}</li>
 *   <li>2-byte and intermediate VT100 escapes (e.g. {@code ESC =}, {@code ESC >}, {@code ESC ( B})</li>
 *   <li>Multi-byte UTF-8 code points split across socket reads</li>
 * </ul>
 */
public final class AnsiStreamSanitizer {

    private static final int MAX_STRING_SEQUENCE_LEN = 4096;

    private enum State {
        NORMAL,
        ESC,
        ESC_INTERMEDIATE,
        CSI,
        OSC,
        OSC_ESC,
        DCS,
        DCS_ESC
    }

    private final CharsetDecoder utf8Decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE);

    private ByteBuffer pendingBytes = ByteBuffer.allocate(8192);
    private State state = State.NORMAL;
    private int stringSeqLen = 0;
    private boolean pendingCarriageReturn = false;

    /**
     * Stateless helper for stripping all ANSI / VT100 / OSC (both {@code BEL} and {@code ESC \} ST)
     * escape sequences from an already-decoded string while preserving line endings.
     */
    public static String stripEscapeSequences(String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        AnsiStreamSanitizer s = new AnsiStreamSanitizer();
        return s.processChars(input, false);
    }

    /**
     * Decodes a raw UTF-8 byte chunk from an SSH PTY stream and strips terminal escape sequences
     * statefully across read boundaries, normalizing {@code CRLF} to {@code LF} for JavaFX {@code TextArea}.
     */
    public synchronized String acceptBytes(byte[] bytes, int offset, int length) {
        if (bytes == null || length <= 0) {
            return "";
        }
        ensureCapacity(length);
        pendingBytes.put(bytes, offset, length);
        pendingBytes.flip();

        CharBuffer charOut = CharBuffer.allocate(pendingBytes.remaining() + 16);
        utf8Decoder.decode(pendingBytes, charOut, false);
        pendingBytes.compact();

        charOut.flip();
        if (!charOut.hasRemaining()) {
            return "";
        }
        return processChars(charOut, true);
    }

    /**
     * Sanitizes a decoded character chunk statefully, normalizing {@code CR}/{@code BEL}/{@code BS}
     * for JavaFX {@code TextArea}.
     */
    public synchronized String acceptText(String chunk) {
        if (chunk == null || chunk.isEmpty()) {
            return "";
        }
        return processChars(chunk, true);
    }

    private void ensureCapacity(int incoming) {
        if (pendingBytes.remaining() >= incoming) {
            return;
        }
        int needed = pendingBytes.position() + incoming;
        int newCap = Math.max(pendingBytes.capacity() * 2, needed + 1024);
        ByteBuffer grown = ByteBuffer.allocate(newCap);
        pendingBytes.flip();
        grown.put(pendingBytes);
        pendingBytes = grown;
    }

    private String processChars(CharSequence seq, boolean normalizeControlChars) {
        StringBuilder out = new StringBuilder(seq.length());
        int len = seq.length();

        for (int i = 0; i < len; i++) {
            char c = seq.charAt(i);

            switch (state) {
                case NORMAL -> {
                    if (c == '\u001B') {
                        state = State.ESC;
                    } else if (c == '\u009B') {
                        state = State.CSI;
                    } else if (c == '\u009D') {
                        state = State.OSC;
                        stringSeqLen = 0;
                    } else if (c == '\u0090' || c == '\u0098' || c == '\u009E' || c == '\u009F') {
                        state = State.DCS;
                        stringSeqLen = 0;
                    } else if (normalizeControlChars) {
                        if (c == '\r') {
                            pendingCarriageReturn = true;
                        } else if (c == '\n') {
                            pendingCarriageReturn = false;
                            out.append('\n');
                        } else if (c == '\u0007' || c == '\u0000') {
                            // Drop BEL and NUL for JavaFX TextArea
                        } else if (c == '\u0008') {
                            pendingCarriageReturn = false;
                            int outLen = out.length();
                            if (outLen > 0 && out.charAt(outLen - 1) != '\n') {
                                out.setLength(outLen - 1);
                            }
                        } else {
                            if (pendingCarriageReturn) {
                                pendingCarriageReturn = false;
                                if (!out.isEmpty() && out.charAt(out.length() - 1) != '\n') {
                                    out.append('\n');
                                }
                            }
                            out.append(c);
                        }
                    } else {
                        out.append(c);
                    }
                }

                case ESC -> {
                    if (c == '[') {
                        state = State.CSI;
                    } else if (c == ']') {
                        state = State.OSC;
                        stringSeqLen = 0;
                    } else if (c == 'P' || c == 'X' || c == '^' || c == '_') {
                        state = State.DCS;
                        stringSeqLen = 0;
                    } else if (c >= 0x20 && c <= 0x2F) {
                        state = State.ESC_INTERMEDIATE;
                    } else if (c >= 0x30 && c <= 0x7E) {
                        // Complete 2-byte ESC sequence (e.g. ESC =, ESC >, ESC M, ESC c)
                        state = State.NORMAL;
                    } else if (c == '\u001B') {
                        state = State.ESC;
                    } else {
                        state = State.NORMAL;
                    }
                }

                case ESC_INTERMEDIATE -> {
                    if (c >= 0x20 && c <= 0x2F) {
                        // Additional intermediate byte
                    } else if (c >= 0x30 && c <= 0x7E) {
                        // Final byte of charset / intermediate sequence (e.g. ESC ( B)
                        state = State.NORMAL;
                    } else if (c == '\u001B') {
                        state = State.ESC;
                    } else {
                        state = State.NORMAL;
                    }
                }

                case CSI -> {
                    if (c >= 0x20 && c <= 0x3F) {
                        // Parameter or intermediate byte
                    } else if (c >= 0x40 && c <= 0x7E) {
                        // Final CSI byte (e.g. m, h, l, H, J, K)
                        state = State.NORMAL;
                    } else if (c == '\u001B') {
                        state = State.ESC;
                    } else if (c == '\n') {
                        state = State.NORMAL;
                        out.append('\n');
                    }
                }

                case OSC -> {
                    if (c == '\u0007' || c == '\u009C') {
                        // Terminated by BEL or 8-bit ST
                        state = State.NORMAL;
                    } else if (c == '\u001B') {
                        state = State.OSC_ESC;
                    } else {
                        stringSeqLen++;
                        if (stringSeqLen > MAX_STRING_SEQUENCE_LEN) {
                            state = State.NORMAL;
                        }
                    }
                }

                case OSC_ESC -> {
                    if (c == '\\') {
                        // Terminated by 7-bit ST (ESC \) — used by systemd OSC 3008!
                        state = State.NORMAL;
                    } else if (c == '[') {
                        state = State.CSI;
                    } else if (c == ']') {
                        state = State.OSC;
                        stringSeqLen = 0;
                    } else if (c == '\u001B') {
                        state = State.OSC_ESC;
                    } else {
                        state = State.NORMAL;
                    }
                }

                case DCS -> {
                    if (c == '\u0007' || c == '\u009C') {
                        state = State.NORMAL;
                    } else if (c == '\u001B') {
                        state = State.DCS_ESC;
                    } else {
                        stringSeqLen++;
                        if (stringSeqLen > MAX_STRING_SEQUENCE_LEN) {
                            state = State.NORMAL;
                        }
                    }
                }

                case DCS_ESC -> {
                    if (c == '\\') {
                        state = State.NORMAL;
                    } else if (c == '[') {
                        state = State.CSI;
                    } else if (c == ']') {
                        state = State.OSC;
                        stringSeqLen = 0;
                    } else {
                        state = State.NORMAL;
                    }
                }
            }
        }

        return out.toString();
    }
}

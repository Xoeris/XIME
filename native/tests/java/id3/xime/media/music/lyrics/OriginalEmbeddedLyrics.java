package xime.media.music.lyrics;

import java.io.FileInputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/** The ID3 lyrics reader as it was in Java (LyricsSystem), kept as the reference for the C++ port. */
final class OriginalEmbeddedLyrics {
    static String extractLyricsBinary(String filePath) {
        try (FileInputStream fis = new FileInputStream(filePath)) {
            byte[] header = new byte[10];
            if (fis.read(header) != 10) return null;

            if (header[0] != 'I' || header[1] != 'D' || header[2] != '3') return null;

            int version = header[3];
            int tagSize = ((header[6] & 0x7F) << 21) | ((header[7] & 0x7F) << 14) |
                          ((header[8] & 0x7F) << 7) | (header[9] & 0x7F);

            int bytesProcessed = 0;
            while (bytesProcessed < tagSize) {
                byte[] frameHeader = new byte[10];
                if (fis.read(frameHeader) != 10) break;
                bytesProcessed += 10;

                if (frameHeader[0] == 0) break; // Padding

                String frameId = new String(frameHeader, 0, 4, StandardCharsets.ISO_8859_1);
                int frameSize;
                if (version == 4) {
                    frameSize = ((frameHeader[4] & 0x7F) << 21) | ((frameHeader[5] & 0x7F) << 14) |
                                ((frameHeader[6] & 0x7F) << 7) | (frameHeader[7] & 0x7F);
                } else {
                    frameSize = ((frameHeader[4] & 0xFF) << 24) | ((frameHeader[5] & 0xFF) << 16) |
                                ((frameHeader[6] & 0xFF) << 8) | (frameHeader[7] & 0xFF);
                }

                if (frameSize <= 0 || frameSize > (tagSize - bytesProcessed)) break;

                if ("USLT".equals(frameId)) {
                    byte[] payload = new byte[frameSize];
                    if (fis.read(payload) == frameSize) {
                        return parseUsltPayload(payload);
                    }
                    break;
                } else {
                    long skipped = fis.skip(frameSize);
                    bytesProcessed += (int) skipped;
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    private static boolean bomAt(byte[] p, int at) {
        return at + 1 < p.length && ((p[at] == (byte) 0xFF && p[at + 1] == (byte) 0xFE)
                || (p[at] == (byte) 0xFE && p[at + 1] == (byte) 0xFF));
    }

    static String parseUsltPayload(byte[] payload) {
        if (payload.length < 5) return null;
        int encoding = payload[0] & 0xFF;
        int textStart = 4;
        // Changed from the original, which cut UTF-16 text in the wrong place after a non-empty description.
        if (encoding == 1 || encoding == 2) {
            if (payload[4] == 0 && payload.length > 5 && payload[5] != 0 && (encoding == 1 || bomAt(payload, 5))) {
                textStart = 5;
            } else {
                while (textStart + 1 < payload.length && (payload[textStart] != 0 || payload[textStart + 1] != 0))
                    textStart += 2;
                textStart += 2;
            }
        } else {
            while (textStart < payload.length && payload[textStart] != 0) textStart++;
            textStart++;
        }

        if (textStart >= payload.length) return null;

        Charset charset;
        switch (encoding) {
            case 1: charset = StandardCharsets.UTF_16; break;
            case 2: charset = StandardCharsets.UTF_16BE; break;
            case 3: charset = StandardCharsets.UTF_8; break;
            default: charset = StandardCharsets.ISO_8859_1; break;
        }
        return new String(payload, textStart, payload.length - textStart, charset).trim();
    }
}

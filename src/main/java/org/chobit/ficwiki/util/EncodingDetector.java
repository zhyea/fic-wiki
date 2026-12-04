package org.chobit.ficwiki.util;

import org.mozilla.universalchardet.UniversalDetector;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * txt 编码探测。策略：BOM → 严格 UTF-8 → juniversalchardet → GB18030 兜底。
 * 《妖刀记》实测为 GB18030 无 BOM，首字节 A1 B6 D1 FD。
 */
public final class EncodingDetector {

    private static final int HEAD_BYTES = 128 * 1024;
    private static final Charset GB18030 = Charset.forName("GB18030");

    private EncodingDetector() {
    }

    public static Charset detect(Path file) throws IOException {
        byte[] head = readHead(file, HEAD_BYTES);

        if (head.length >= 3 && (head[0] & 0xFF) == 0xEF && (head[1] & 0xFF) == 0xBB && (head[2] & 0xFF) == 0xBF) {
            return StandardCharsets.UTF_8;
        }
        if (head.length >= 2 && (head[0] & 0xFF) == 0xFF && (head[1] & 0xFF) == 0xFE) {
            return StandardCharsets.UTF_16LE;
        }
        if (head.length >= 2 && (head[0] & 0xFF) == 0xFE && (head[1] & 0xFF) == 0xFF) {
            return StandardCharsets.UTF_16BE;
        }

        if (isValidUtf8(head)) {
            return StandardCharsets.UTF_8;
        }

        String guessed = guessByDetector(head);
        if (guessed != null) {
            try {
                Charset cs = Charset.forName(guessed);
                if (cs.name().toUpperCase().contains("GB")) {
                    return GB18030;
                }
                return cs;
            } catch (Exception ignored) {
                // 落到 GB18030
            }
        }
        return GB18030;
    }

    public static String readAll(Path file) throws IOException {
        Charset cs = detect(file);
        return Files.readString(file, cs);
    }

    static boolean isValidUtf8(byte[] bytes) {
        // 截断可能落在多字节字符中间，逐级回退尾部再判
        for (int trim = 0; trim <= 3 && trim < bytes.length; trim++) {
            int len = bytes.length - trim;
            ByteBuffer buf = ByteBuffer.wrap(bytes, 0, len);
            try {
                StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(buf);
                return true;
            } catch (CharacterCodingException ignored) {
                // try shorter
            }
        }
        return false;
    }

    private static String guessByDetector(byte[] head) {
        UniversalDetector detector = new UniversalDetector(null);
        detector.handleData(head, 0, head.length);
        detector.dataEnd();
        return detector.getDetectedCharset();
    }

    private static byte[] readHead(Path file, int maxBytes) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            return in.readNBytes(maxBytes);
        }
    }
}

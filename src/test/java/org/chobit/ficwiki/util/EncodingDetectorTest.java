package org.chobit.ficwiki.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class EncodingDetectorTest {

    private static final Charset GB18030 = Charset.forName("GB18030");
    private static final String LONG_CN =
            "东海湖阴城郊，断肠湖南岸簷前雨瀑飞泄，打得湖面云气蒸缭。".repeat(40);

    @TempDir
    Path tmp;

    @Test
    void detectsUtf8WithoutBom() throws IOException {
        Path f = tmp.resolve("utf8.txt");
        Files.write(f, LONG_CN.getBytes(StandardCharsets.UTF_8));
        assertThat(EncodingDetector.detect(f)).isEqualTo(StandardCharsets.UTF_8);
    }

    @Test
    void detectsUtf8Bom() throws IOException {
        Path f = tmp.resolve("bom.txt");
        byte[] body = LONG_CN.getBytes(StandardCharsets.UTF_8);
        byte[] all = new byte[body.length + 3];
        all[0] = (byte) 0xEF;
        all[1] = (byte) 0xBB;
        all[2] = (byte) 0xBF;
        System.arraycopy(body, 0, all, 3, body.length);
        Files.write(f, all);
        assertThat(EncodingDetector.detect(f)).isEqualTo(StandardCharsets.UTF_8);
    }

    @Test
    void gb18030IsDecodableWithDetectedCharset() throws IOException {
        Path f = tmp.resolve("gb.txt");
        Files.write(f, LONG_CN.getBytes(GB18030));
        Charset detected = EncodingDetector.detect(f);
        // 断言本质行为：探测结果必须能无损还原原文，而非断言具体名称
        assertThat(Files.readString(f, detected)).isEqualTo(LONG_CN);
    }

    @Test
    void readsWithDetectedCharset() throws IOException {
        Path f = tmp.resolve("gb2.txt");
        Files.write(f, LONG_CN.getBytes(GB18030));
        assertThat(EncodingDetector.readAll(f)).isEqualTo(LONG_CN);
    }
}

package org.chobit.ficwiki.settings;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 配置的双向命名契约。
 *
 * <p>页面提交 camelCase、写盘用 kebab-case。这两条路必须都能进值 ——
 * 少了任意一条，保存会「成功」但值不变，还会把旧配置覆盖成默认值。
 */
class ModelSettingsJsonTest {

    private final ObjectMapper json = new ObjectMapper();
    private final ObjectMapper yaml = new ObjectMapper(new YAMLFactory());

    @Test
    @DisplayName("页面提交的 camelCase 必须能进值")
    void bindsCamelCaseFromPage() throws Exception {
        String body = """
                {"baseUrl":"http://127.0.0.1:11434","model":"gpt-oss:20b","numCtx":16384,
                 "temperature":0.3,"numPredict":3000,"chunkChars":1500,
                 "keepAlive":"1h","timeoutSeconds":600}
                """;

        ModelSettings s = json.readValue(body, ModelSettings.class);

        assertEquals("http://127.0.0.1:11434", s.getBaseUrl());
        assertEquals(16384, s.getNumCtx());
        assertEquals(0.3, s.getTemperature());
        assertEquals(3000, s.getNumPredict());
        assertEquals(1500, s.getChunkChars());
        assertEquals("1h", s.getKeepAlive());
        assertEquals(600, s.getTimeoutSeconds());
    }

    @Test
    @DisplayName("YAML 的 kebab-case 同样能进值")
    void bindsKebabCaseFromYaml() throws Exception {
        String body = """
                base-url: "http://127.0.0.1:11434"
                model: "gpt-oss:20b"
                num-ctx: 8192
                temperature: 0.1
                num-predict: 2500
                chunk-chars: 2200
                keep-alive: "20m"
                timeout-seconds: 900
                """;

        ModelSettings s = yaml.readValue(body, ModelSettings.class);

        assertEquals(8192, s.getNumCtx());
        assertEquals(2500, s.getNumPredict());
        assertEquals(2200, s.getChunkChars());
        assertEquals("20m", s.getKeepAlive());
    }
}

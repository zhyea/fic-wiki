package org.chobit.ficwiki.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Ollama 客户端。两件事：
 * <ul>
 *   <li>{@code listModels} 只读探针，给 studio 模型配置下拉用，异常一律收敛不抛；</li>
 *   <li>{@code chat} 结构化推理，供抽取管线调用，走 {@code format} 传 JSON Schema，
 *       并在请求里显式 {@code think=false}（qwen3 系默认思考会吃掉生成预算）。</li>
 * </ul>
 */
@Component
public class OllamaClient {

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .build();

    private final ObjectMapper mapper = new ObjectMapper();

    public record InstalledModel(String name, String digest, long sizeBytes) {

        public String getSizeLabel() {
            if (sizeBytes <= 0) {
                return "-";
            }
            double gb = sizeBytes / 1024.0 / 1024.0 / 1024.0;
            return String.format("%.1f GB", gb);
        }

        public String getShortDigest() {
            return digest == null || digest.isBlank() ? "-" : digest.substring(0, Math.min(12, digest.length()));
        }
    }

    public record TagsResult(boolean ok, String error, List<InstalledModel> models) {

        public static TagsResult failed(String error) {
            return new TagsResult(false, error, List.of());
        }
    }

    public record ChatOptions(
            String model,
            int numCtx,
            double temperature,
            int numPredict,
            String keepAlive,
            int timeoutSeconds
    ) {
    }

    public record ChatResult(
            boolean ok,
            String error,
            String content,
            long elapsedMs,
            int promptTokens,
            int evalTokens
    ) {

        public static ChatResult failed(String error, long elapsedMs) {
            return new ChatResult(false, error, null, elapsedMs, 0, 0);
        }
    }

    public TagsResult listModels(String baseUrl) {
        String base = normalize(baseUrl);
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(base + "/api/tags"))
                    .timeout(Duration.ofSeconds(3))
                    .GET()
                    .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200) {
                return TagsResult.failed("Ollama 返回 HTTP " + resp.statusCode());
            }
            JsonNode root = mapper.readTree(resp.body());
            List<InstalledModel> models = new ArrayList<>();
            for (JsonNode m : root.path("models")) {
                String name = m.path("name").asText("");
                if (!name.isBlank()) {
                    models.add(new InstalledModel(name, m.path("digest").asText(""), m.path("size").asLong(0)));
                }
            }
            models.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
            return new TagsResult(true, null, models);
        } catch (IllegalArgumentException e) {
            return TagsResult.failed("地址不合法: " + base);
        } catch (java.net.ConnectException e) {
            return TagsResult.failed("连不上 " + base + "（Ollama 未启动？）");
        } catch (java.net.http.HttpConnectTimeoutException e) {
            return TagsResult.failed("连接超时: " + base);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return TagsResult.failed("请求被中断");
        } catch (Exception e) {
            return TagsResult.failed(e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    /**
     * 带 JSON Schema 约束的单轮推理。schema 为 null 时不限制输出格式。
     */
    public ChatResult chat(String baseUrl, ChatOptions opt, String system, String user, JsonNode schema) {
        String base = normalize(baseUrl);
        long started = System.currentTimeMillis();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", opt.model());
        body.put("stream", false);
        body.put("think", false);
        if (schema != null) {
            body.put("format", schema);
        }
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("num_ctx", opt.numCtx());
        options.put("temperature", opt.temperature());
        options.put("num_predict", opt.numPredict());
        body.put("options", options);
        if (opt.keepAlive() != null && !opt.keepAlive().isBlank()) {
            body.put("keep_alive", opt.keepAlive());
        }
        body.put("messages", List.of(
                Map.of("role", "system", "content", system),
                Map.of("role", "user", "content", user)
        ));

        try {
            byte[] payload = mapper.writeValueAsBytes(body);
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(base + "/api/chat"))
                    .timeout(Duration.ofSeconds(Math.max(30, opt.timeoutSeconds())))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(payload))
                    .build();

            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            long elapsed = System.currentTimeMillis() - started;

            if (resp.statusCode() != 200) {
                return ChatResult.failed("Ollama 返回 HTTP " + resp.statusCode() + ": " + brief(resp.body()), elapsed);
            }
            JsonNode root = mapper.readTree(resp.body());
            String content = root.path("message").path("content").asText("");
            if (content.isBlank()) {
                return ChatResult.failed("模型返回空内容", elapsed);
            }
            return new ChatResult(true, null, content, elapsed,
                    root.path("prompt_eval_count").asInt(0),
                    root.path("eval_count").asInt(0));
        } catch (IllegalArgumentException e) {
            return ChatResult.failed("地址不合法: " + base, System.currentTimeMillis() - started);
        } catch (java.net.ConnectException e) {
            return ChatResult.failed("连不上 " + base + "（Ollama 未启动？）", System.currentTimeMillis() - started);
        } catch (java.net.http.HttpTimeoutException e) {
            return ChatResult.failed("推理超时（" + opt.timeoutSeconds() + "s）", System.currentTimeMillis() - started);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ChatResult.failed("请求被中断", System.currentTimeMillis() - started);
        } catch (Exception e) {
            return ChatResult.failed(e.getClass().getSimpleName() + ": " + e.getMessage(),
                    System.currentTimeMillis() - started);
        }
    }

    private static String brief(String text) {
        if (text == null) {
            return "";
        }
        String t = text.strip();
        return t.length() > 200 ? t.substring(0, 200) + "..." : t;
    }

    private static String normalize(String baseUrl) {
        String v = baseUrl == null ? "" : baseUrl.trim();
        while (v.endsWith("/")) {
            v = v.substring(0, v.length() - 1);
        }
        return v;
    }
}

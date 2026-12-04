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
import java.util.List;

/**
 * 只读的 Ollama 探针：列已安装模型、探连通性。
 *
 * <p>studio 页面用它在「模型配置」里给出可选择列表。任何网络异常都收敛成
 * {@code Result.ok=false} + 中文错误信息，不抛异常、不阻塞页面渲染。
 */
@Component
public class OllamaClient {

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .build();

    private final ObjectMapper mapper = new ObjectMapper();

    public record InstalledModel(String name, long sizeBytes) {

        public String getSizeLabel() {
            if (sizeBytes <= 0) {
                return "-";
            }
            double gb = sizeBytes / 1024.0 / 1024.0 / 1024.0;
            return String.format("%.1f GB", gb);
        }
    }

    public record TagsResult(boolean ok, String error, List<InstalledModel> models) {

        public static TagsResult failed(String error) {
            return new TagsResult(false, error, List.of());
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
                    models.add(new InstalledModel(name, m.path("size").asLong(0)));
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

    private static String normalize(String baseUrl) {
        String v = baseUrl == null ? "" : baseUrl.trim();
        while (v.endsWith("/")) {
            v = v.substring(0, v.length() - 1);
        }
        return v;
    }
}

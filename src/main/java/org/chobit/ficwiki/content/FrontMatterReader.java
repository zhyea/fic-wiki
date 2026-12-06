package org.chobit.ficwiki.content;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 解析 Markdown 的 YAML front matter。
 *
 * <pre>
 * ---
 * id: c0001
 * title: "第一章 雪落长街"
 * ---
 * 正文...
 * </pre>
 */
public final class FrontMatterReader {

    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private FrontMatterReader() {
    }

    public record Parsed(Map<String, Object> frontMatter, String body, int bodyStartLine) {
    }

    public static Parsed parse(String fileLabel, String rawText) {
        String text = normalize(rawText);
        String[] lines = text.split("\n", -1);

        int open = -1;
        int close = -1;
        for (int i = 0; i < lines.length; i++) {
            String t = lines[i].trim();
            if (open < 0) {
                if (t.isEmpty()) {
                    continue;
                }
                if ("---".equals(t)) {
                    open = i;
                    continue;
                }
                throw new ContentException(fileLabel, i + 1, "缺少 front matter，文件必须以 --- 开头");
            }
            if ("---".equals(t)) {
                close = i;
                break;
            }
        }

        if (open < 0) {
            throw new ContentException(fileLabel, 1, "front matter 起始标记 --- 未找到");
        }
        if (close < 0) {
            throw new ContentException(fileLabel, open + 2, "front matter 结束标记 --- 未找到");
        }

        String yaml = joinRange(lines, open + 1, close);

        Map<String, Object> frontMatter;
        if (yaml.isBlank()) {
            frontMatter = new LinkedHashMap<>();
        } else {
            try {
                frontMatter = YAML.readValue(yaml, MAP_TYPE);
            } catch (Exception e) {
                throw new ContentException(fileLabel, open + 2, "front matter YAML 解析失败: " + e.getMessage());
            }
        }

        String body = joinRange(lines, close + 1, lines.length);
        return new Parsed(frontMatter, body, close + 2);
    }

    /**
     * 统一换行符并去掉 BOM。
     *
     * <p>public 是因为写回侧（{@code EntityWriter}）必须用同一套规范化 —— 读写两边对换行的判断
     * 一旦不一致，就会出现「内容没改却整份 diff」。
     */
    public static String normalize(String text) {
        String t = text.replace("\r\n", "\n").replace("\r", "\n");
        if (!t.isEmpty() && t.charAt(0) == '\uFEFF') {
            t = t.substring(1);
        }
        return t;
    }

    private static String joinRange(String[] lines, int fromInclusive, int toExclusive) {
        if (fromInclusive >= toExclusive) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = fromInclusive; i < toExclusive; i++) {
            if (i > fromInclusive) {
                sb.append('\n');
            }
            sb.append(lines[i]);
        }
        return sb.toString();
    }

    static List<String> splitLines(String text) {
        return List.of(text.split("\n", -1));
    }
}

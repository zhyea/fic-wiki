package org.chobit.ficwiki.content;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.chobit.ficwiki.config.WikiProperties;
import org.chobit.ficwiki.model.Chapter;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * 从 content/chapters/*.md 加载章节。front matter 未知字段按严格模式报错。
 */
@Component
public class ChapterLoader {

    private final WikiProperties props;
    private final ObjectMapper mapper = new ObjectMapper();

    public ChapterLoader(WikiProperties props) {
        this.props = props;
    }

    public List<Chapter> loadAll() {
        Path dir = props.chaptersPath();
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.list(dir)) {
            return stream
                    .filter(p -> p.getFileName().toString().endsWith(".md"))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .map(this::load)
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException("读取章节目录失败: " + dir, e);
        }
    }

    public Chapter load(Path file) {
        String raw;
        try {
            raw = Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("读取章节失败: " + file, e);
        }

        String label = props.contentPath().relativize(file).toString().replace('\\', '/');
        FrontMatterReader.Parsed parsed = FrontMatterReader.parse(label, raw);

        Map<String, Object> data = new LinkedHashMap<>(parsed.frontMatter());
        // 与 ImportCommand 写入时的 strip 保持一致，否则 sourceHash 必然失配
        data.put("body", parsed.body().strip());

        try {
            return mapper.convertValue(data, Chapter.class);
        } catch (IllegalArgumentException e) {
            throw new ContentException(label, parsed.bodyStartLine(),
                    "front matter 字段不合法: " + rootMessage(e));
        }
    }

    private static String rootMessage(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        return t.getMessage();
    }
}

package org.chobit.ficwiki.content;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.chobit.ficwiki.book.BookPaths;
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
 * 从 {@code content/books/<code>/chapters/*.md} 加载章节。front matter 未知字段按严格模式报错。
 *
 * <p>路径由 {@link BookPaths} 传进来，而不是在底层从全局配置现算 ——
 * 一次请求/一次命令读哪本书是明确的，不在深处再猜一遍。
 */
@Component
public class ChapterLoader {

    private final ObjectMapper mapper = new ObjectMapper();

    public List<Chapter> loadAll(BookPaths paths) {
        Path dir = paths.chapters();
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.list(dir)) {
            return stream
                    .filter(p -> p.getFileName().toString().endsWith(".md"))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .map(p -> load(paths, p))
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException("读取章节目录失败: " + dir, e);
        }
    }

    public Chapter load(BookPaths paths, Path file) {
        String raw;
        try {
            raw = Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("读取章节失败: " + file, e);
        }

        String label = paths.content().relativize(file).toString().replace('\\', '/');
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

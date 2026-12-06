package org.chobit.ficwiki.wiki;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.chobit.ficwiki.content.FrontMatterReader;
import org.chobit.ficwiki.model.Entity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * 从 {@code content/books/<code>/wiki/**&#47;*.md} 读词条。
 *
 * <p>只干两件事：{@code entity-import} 把 md 搬进库、{@code wiki.memory.mode=file} 时让离线
 * 构建仍能读到词条。运行期的正常路径是库，不是这里 —— 别在 studio / check / build 里加对它的调用。
 *
 * <p>单条解析失败不影响其它词条：错误收集后交回调用方展示，不抛异常。
 * 一条脏 front matter 让整个关系图打不开是不可接受的。
 */
public final class EntityMarkdown {

    private static final Logger log = LoggerFactory.getLogger(EntityMarkdown.class);

    private EntityMarkdown() {
    }

    /** 扫描结果：成功的词条 + 失败的原因（带文件名，便于直接去改）。 */
    public record Scan(List<Entity> entities, List<String> errors) {
        public Scan {
            entities = List.copyOf(entities);
            errors = List.copyOf(errors);
        }
    }

    /** 递归扫描 wiki 目录（深度 3 足够覆盖 {@code wiki/<type>/<id>.md}）。 */
    public static Scan scan(Path wikiDir, Path contentRoot) {
        if (!Files.isDirectory(wikiDir)) {
            return new Scan(List.of(), List.of());
        }
        ObjectMapper mapper = new ObjectMapper();
        List<Entity> entities = new ArrayList<>();
        List<String> errors = new ArrayList<>();

        try (Stream<Path> stream = Files.walk(wikiDir, 3)) {
            List<Path> files = stream
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".md"))
                    .sorted(Comparator.comparing(Path::toString))
                    .toList();

            for (Path file : files) {
                String label = contentRoot.relativize(file).toString().replace('\\', '/');
                try {
                    entities.add(parse(mapper, file, label));
                } catch (Exception e) {
                    errors.add(label + " — " + rootMessage(e));
                    log.warn("词条解析失败 {}: {}", label, e.getMessage());
                }
            }
        } catch (IOException e) {
            errors.add("扫描 " + wikiDir + " 失败: " + e.getMessage());
        }
        return new Scan(entities, errors);
    }

    private static Entity parse(ObjectMapper mapper, Path file, String label) throws IOException {
        String raw = Files.readString(file, StandardCharsets.UTF_8);
        FrontMatterReader.Parsed parsed = FrontMatterReader.parse(label, raw);
        Map<String, Object> data = new LinkedHashMap<>(parsed.frontMatter());
        data.put("body", parsed.body().strip());
        return mapper.convertValue(data, Entity.class);
    }

    private static String rootMessage(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        return t.getMessage() == null ? e.getClass().getSimpleName() : t.getMessage();
    }
}

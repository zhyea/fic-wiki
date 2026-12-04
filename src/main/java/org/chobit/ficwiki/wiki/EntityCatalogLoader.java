package org.chobit.ficwiki.wiki;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.chobit.ficwiki.config.WikiProperties;
import org.chobit.ficwiki.content.FrontMatterReader;
import org.chobit.ficwiki.model.Entity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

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
 * 读取 content/wiki/**&#47;*.md 词条。
 *
 * <p>studio 是只读浏览台：单条词条解析失败不影响其它词条，错误收集后在页面上列出，
 * 不在这里抛异常（否则一条脏数据就能让整站打不开）。
 */
@Component
public class EntityCatalogLoader {

    private static final Logger log = LoggerFactory.getLogger(EntityCatalogLoader.class);

    private final WikiProperties props;
    private final ObjectMapper mapper = new ObjectMapper();

    public EntityCatalogLoader(WikiProperties props) {
        this.props = props;
    }

    public EntityCatalog load() {
        Path dir = props.wikiPath();
        if (!Files.isDirectory(dir)) {
            return new EntityCatalog(List.of(), List.of(), Map.of());
        }

        List<Entity> entities = new ArrayList<>();
        List<String> errors = new ArrayList<>();

        try (Stream<Path> stream = Files.walk(dir, 3)) {
            List<Path> files = stream
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".md"))
                    .sorted(Comparator.comparing(Path::toString))
                    .toList();

            for (Path file : files) {
                String label = props.contentPath().relativize(file).toString().replace('\\', '/');
                try {
                    entities.add(parse(file, label));
                } catch (Exception e) {
                    errors.add(label + " — " + rootMessage(e));
                    log.warn("词条解析失败 {}: {}", label, e.getMessage());
                }
            }
        } catch (IOException e) {
            errors.add("扫描 content/wiki 失败: " + e.getMessage());
        }

        Map<String, Entity> byId = new LinkedHashMap<>();
        for (Entity e : entities) {
            byId.put(e.id(), e);
        }
        entities.sort(Comparator.comparing(e -> e.title() == null ? "" : e.title()));
        return new EntityCatalog(entities, errors, byId);
    }

    private Entity parse(Path file, String label) throws IOException {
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

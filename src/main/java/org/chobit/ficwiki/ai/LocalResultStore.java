package org.chobit.ficwiki.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.chobit.ficwiki.config.WikiProperties;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * content/_ai/local/{chapterId}.json 的读写。
 *
 * <p>每章抽取结果独立落盘，重跑时按「文件存在 + 模型一致」跳过 —— 本地推理 8–12 小时，
 * 中途中断是常态，断点续跑不是优化项而是必需项。
 */
@Component
public class LocalResultStore {

    private final WikiProperties props;
    private final ObjectMapper mapper = new ObjectMapper();

    public LocalResultStore(WikiProperties props) {
        this.props = props;
    }

    public Path localDir() {
        return props.aiPath().resolve("local");
    }

    public Path fileOf(String chapterId) {
        return localDir().resolve(chapterId + ".json");
    }

    public boolean isDone(String chapterId, String model) {
        Path p = fileOf(chapterId);
        if (!Files.isRegularFile(p)) {
            return false;
        }
        try {
            JsonNode root = mapper.readTree(p.toFile());
            String storedModel = root.path("model").asText("");
            return model.equals(storedModel);
        } catch (IOException e) {
            return false;
        }
    }

    public void save(EntityExtractor.Extraction extraction, String modelDigest) throws IOException {
        Files.createDirectories(localDir());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("chapterId", extraction.chapterId());
        payload.put("model", extraction.model());
        payload.put("modelDigest", modelDigest == null ? "" : modelDigest);
        payload.put("extractedAt", OffsetDateTime.now().toString());
        payload.put("chunkChars", extraction.chunkChars());
        payload.put("rejected", extraction.rejected());
        payload.put("characters", extraction.characters());
        payload.put("relations", extraction.relations());
        payload.put("blocks", extraction.blocks());
        mapper.writerWithDefaultPrettyPrinter().writeValue(fileOf(extraction.chapterId()).toFile(), payload);
    }

    public record StoredCharacter(String name, List<String> aliases, String quote) {
    }

    public record StoredRelation(String from, String to, String kind, String quote) {
    }

    public record StoredExtraction(
            String chapterId,
            String model,
            String modelDigest,
            int rejected,
            List<StoredCharacter> characters,
            List<StoredRelation> relations
    ) {
    }

    public List<StoredExtraction> loadAll() {
        Path dir = localDir();
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        List<StoredExtraction> out = new ArrayList<>();
        try (Stream<Path> stream = Files.list(dir)) {
            List<Path> files = stream
                    .filter(p -> p.getFileName().toString().endsWith(".json"))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();

            for (Path file : files) {
                try {
                    JsonNode root = mapper.readTree(file.toFile());
                    List<StoredCharacter> chars = new ArrayList<>();
                    for (JsonNode c : root.path("characters")) {
                        List<String> aliases = new ArrayList<>();
                        for (JsonNode a : c.path("aliases")) {
                            aliases.add(a.asText(""));
                        }
                        chars.add(new StoredCharacter(
                                c.path("name").asText(""),
                                aliases,
                                c.path("quote").asText("")));
                    }
                    List<StoredRelation> rels = new ArrayList<>();
                    for (JsonNode r : root.path("relations")) {
                        rels.add(new StoredRelation(
                                r.path("from").asText(""),
                                r.path("to").asText(""),
                                r.path("kind").asText(""),
                                r.path("quote").asText("")));
                    }
                    out.add(new StoredExtraction(
                            root.path("chapterId").asText(file.getFileName().toString().replace(".json", "")),
                            root.path("model").asText(""),
                            root.path("modelDigest").asText(""),
                            root.path("rejected").asInt(0),
                            chars,
                            rels));
                } catch (IOException e) {
                    // 单文件损坏不阻断整批
                }
            }
        } catch (IOException e) {
            return List.of();
        }
        return out;
    }
}

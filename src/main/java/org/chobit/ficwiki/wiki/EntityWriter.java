package org.chobit.ficwiki.wiki;

import org.chobit.ficwiki.book.BookPaths;
import org.chobit.ficwiki.content.FrontMatterReader;
import org.chobit.ficwiki.model.Entity;
import org.chobit.ficwiki.model.EntityType;
import org.chobit.ficwiki.model.Relation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * 词条写回：{@code content/books/<code>/wiki/<type>/<id>.md}。
 *
 * <p><b>文本级补丁，不用 Jackson 重新序列化</b>：词条文件是给人读、要进 git diff 的。
 * 整份重新序列化会把字段顺序、引号风格、{@code ai} 段全翻一遍，保存一次 diff 一片红，
 * 真改动被淹掉。这里只替换目标键所在的行，其余行逐字保留。
 *
 * <p>写盘前备份到 {@code _review/entity-backup/}，先写临时文件再原子替换 —— 中途失败不会留下半截词条。
 */
@Component
public class EntityWriter {

    private static final Logger log = LoggerFactory.getLogger(EntityWriter.class);

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    /** 写回词条，返回落盘路径。 */
    public Path write(BookPaths paths, Entity entity) throws IOException {
        Path file = resolveFile(paths, entity);
        String raw = Files.isRegularFile(file)
                ? Files.readString(file, StandardCharsets.UTF_8)
                : newTemplate(entity);

        String text = FrontMatterReader.normalize(raw);
        String[] lines = text.split("\n", -1);
        int open = indexOf(lines, "---", 0);
        int close = indexOf(lines, "---", open + 1);
        if (open < 0 || close < 0) {
            throw new IOException("词条缺少 front matter 边界: " + file);
        }

        List<String> fm = new ArrayList<>();
        for (int i = open + 1; i < close; i++) {
            fm.add(lines[i]);
        }

        fm = patchScalar(fm, "title", quoted(entity.title()));
        fm = patchScalar(fm, "aliases", arrayLiteral(entity.aliases()));
        fm = patchScalar(fm, "tags", arrayLiteral(entity.tags()));
        fm = patchScalar(fm, "status", entity.status().code());
        fm = patchScalar(fm, "spoilerLevel", String.valueOf(entity.spoilerLevel()));
        fm = patchScalar(fm, "firstAppear", scalarOrQuoted(entity.firstAppear()));
        fm = patchOptional(fm, "faction", entity.faction());
        fm = patchOptional(fm, "portrait", entity.portrait());
        fm = patchRelations(fm, entity.relations());

        String body = entity.body() == null ? "" : entity.body().strip();
        StringBuilder out = new StringBuilder();
        out.append("---\n");
        for (String line : fm) {
            out.append(line).append('\n');
        }
        out.append("---\n");
        if (!body.isEmpty()) {
            out.append('\n').append(body).append('\n');
        }

        backup(paths, file);
        atomicWrite(file, out.toString());
        log.info("已保存词条: {} ({} 字)", file, body.length());
        return file;
    }

    // ---------------------------------------------------------------- 键替换

    /** 替换单行标量键；键不存在则抛错（词条结构固定，缺键说明文件已损坏）。 */
    private static List<String> patchScalar(List<String> fm, String key, String value) {
        int at = keyIndex(fm, key);
        if (at < 0) {
            throw new IllegalStateException("词条缺少必填键: " + key);
        }
        List<String> out = new ArrayList<>(fm);
        out.set(at, key + ": " + value);
        return out;
    }

    /** 可选键：有值就写，无值就把原来的行删掉，保持文件干净。 */
    private static List<String> patchOptional(List<String> fm, String key, String value) {
        int at = keyIndex(fm, key);
        List<String> out = new ArrayList<>(fm);
        boolean blank = value == null || value.isBlank();
        if (at >= 0) {
            if (blank) {
                out.remove(at);
            } else {
                out.set(at, key + ": " + quoted(value.strip()));
            }
        } else if (!blank) {
            int anchor = keyIndex(out, "firstAppear");
            out.add(anchor < 0 ? out.size() : anchor + 1, key + ": " + quoted(value.strip()));
        }
        return out;
    }

    /** relations 块整体重建；空关系时整块删除（既有文件就是这么省略的，不写 {@code relations: []}）。 */
    private static List<String> patchRelations(List<String> fm, List<Relation> relations) {
        int start = keyIndex(fm, "relations");
        int end = start < 0 ? -1 : blockEnd(fm, start);

        List<String> block = new ArrayList<>();
        if (relations != null && !relations.isEmpty()) {
            block.add("relations:");
            for (Relation r : relations) {
                block.add("  - target: " + scalarOrQuoted(r.target()));
                block.add("    kind: " + quoted(r.kind()));
                if (r.note() != null && !r.note().isBlank()) {
                    block.add("    note: " + quoted(r.note()));
                }
                block.add("    sourceRefs: " + arrayLiteral(r.sourceRefs()));
                block.add("    quote: " + quoted(r.quote()));
            }
        }

        List<String> out = new ArrayList<>(fm);
        if (start < 0) {
            if (!block.isEmpty()) {
                int anchor = keyIndex(out, "firstAppear");
                int at = anchor < 0 ? out.size() : anchor + 1;
                out.addAll(at, block);
            }
            return out;
        }
        out.subList(start, end).clear();
        out.addAll(start, block);
        return out;
    }

    // ---------------------------------------------------------------- 文本工具

    private static int keyIndex(List<String> lines, String key) {
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.startsWith(key + ":")) {
                return i;
            }
        }
        return -1;
    }

    /** 块结束位置：从 next 起跳过缩进行，返回第一个顶格行（或文件末尾）。 */
    private static int blockEnd(List<String> lines, int when) {
        int i = when + 1;
        while (i < lines.size() && (lines.get(i).isEmpty() || Character.isWhitespace(lines.get(i).charAt(0)))) {
            i++;
        }
        return i;
    }

    private static int indexOf(String[] lines, String target, int from) {
        for (int i = Math.max(0, from); i < lines.length; i++) {
            if (target.equals(lines[i].trim())) {
                return i;
            }
        }
        return -1;
    }

    private static String quoted(String v) {
        return '"' + (v == null ? "" : v.replace("\\", "\\\\").replace("\"", "\\\"")) + '"';
    }

    /** id 类短串（{@code c0001}、{@code char-xxx}）按既有写法不加引号。 */
    private static String scalarOrQuoted(String v) {
        if (v == null || v.isBlank()) {
            return quoted("");
        }
        String s = v.strip();
        return s.matches("[A-Za-z0-9._-]+") ? s : quoted(s);
    }

    private static String arrayLiteral(List<String> values) {
        if (values == null || values.isEmpty()) {
            return "[]";
        }
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(quoted(values.get(i).strip()));
        }
        return sb.append(']').toString();
    }

    /** 新建词条时的最小骨架（正常编辑不会走到这里，留作兜底）。 */
    private static String newTemplate(Entity e) {
        EntityType type = e.type();
        return "---\n"
                + "id: " + scalarOrQuoted(e.id()) + "\n"
                + "type: " + (type == null ? "character" : type.code()) + "\n"
                + "title: " + quoted(e.title()) + "\n"
                + "aliases: []\n"
                + "tags: []\n"
                + "status: " + e.status().code() + "\n"
                + "spoilerLevel: " + e.spoilerLevel() + "\n"
                + "firstAppear: \n"
                + "---\n";
    }

    /** 定位词条文件：按类型目录 + id 推导；找不到再退化成按 id 全目录搜索。 */
    private Path resolveFile(BookPaths paths, Entity entity) throws IOException {
        EntityType type = entity.type();
        if (type != null) {
            Path candidate = paths.wiki().resolve(type.dirName()).resolve(entity.id() + ".md");
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
        }
        try (var stream = Files.walk(paths.wiki(), 3)) {
            return stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().equals(entity.id() + ".md"))
                    .findFirst()
                    .orElseGet(() -> type == null
                            ? paths.wiki().resolve(entity.id() + ".md")
                            : paths.wiki().resolve(type.dirName()).resolve(entity.id() + ".md"));
        }
    }

    /** 写前留档：同一秒内多次保存会追加序号，不覆盖上一次的备份。 */
    private void backup(BookPaths paths, Path file) throws IOException {
        if (!Files.isRegularFile(file)) {
            return;
        }
        Path dir = paths.review().resolve("entity-backup");
        Files.createDirectories(dir);
        String base = file.getFileName().toString() + "." + TS.format(LocalDateTime.now());
        Path target = dir.resolve(base);
        int n = 1;
        while (Files.exists(target)) {
            target = dir.resolve(base + "-" + n++);
        }
        Files.copy(file, target, StandardCopyOption.COPY_ATTRIBUTES);
    }

    private static void atomicWrite(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(tmp, content, StandardCharsets.UTF_8);
        try {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}

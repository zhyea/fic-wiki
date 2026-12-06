package org.chobit.ficwiki.wiki;

import org.chobit.ficwiki.book.BookPaths;
import org.chobit.ficwiki.model.Entity;
import org.chobit.ficwiki.model.EntityStatus;
import org.chobit.ficwiki.model.Relation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 词条写回的保真性：只改目标行，其余逐字保留。
 *
 * <p>这条测试守的是「保存一次、git diff 只含语义变更」这个承诺 —— 一旦有人图省事改用
 * Jackson 整份序列化，字段顺序、引号风格和 ai 段会一起翻新，diff 会烂成一片红。
 */
class EntityWriterTest {

    private static final String SOURCE = """
            ---
            id: char-cai-lan
            type: character
            title: "采蓝"
            aliases: []
            tags: []
            status: draft
            spoilerLevel: 0
            firstAppear: c0001
            relations:
              - target: char-huang-ying
                kind: "同门"
                sourceRefs: ["c0003", "c0007"]
                quote: "采蓝双脚颤得无法行走，黄缨搀她离开。"
            ai:
              model: "gpt-oss:20b"
              modelDigest: "17052f91a42e"
              generatedAt: "2026-12-05T11:53:30+08:00"
              reviewed: true
            ---

            ## 出处

            首次出现于 [[c0001]]。
            """;

    @Test
    @DisplayName("改标题与别名后，ai 段与其他行逐字不变")
    void patchKeepsEverythingElseIntact(@TempDir Path root) throws Exception {
        BookPaths paths = paths(root);
        Path file = writeSource(paths);

        EntityCatalog catalog = new EntityCatalogLoader(null).load(paths);
        Entity origin = catalog.byId().get("char-cai-lan");
        Entity edited = new Entity(origin.id(), origin.type(), "采蓝（改）",
                List.of("蓝妹", "阿蓝"), origin.tags(), EntityStatus.PUBLISHED, 2,
                origin.firstAppear(), origin.faction(), origin.portrait(),
                origin.relations(), origin.properties(), origin.ai(), origin.body());

        new EntityWriter().write(paths, edited);
        String after = Files.readString(file, StandardCharsets.UTF_8);

        assertTrue(after.contains("title: \"采蓝（改）\""), "标题未写回");
        assertTrue(after.contains("aliases: [\"蓝妹\", \"阿蓝\"]"), "别名未写回");
        assertTrue(after.contains("status: published"));
        assertTrue(after.contains("spoilerLevel: 2"));
        assertTrue(after.contains("firstAppear: c0001"), "id 类短串不应加引号");

        assertTrue(after.contains("  model: \"gpt-oss:20b\""));
        assertTrue(after.contains("  modelDigest: \"17052f91a42e\""));
        assertTrue(after.contains("  reviewed: true"));
        assertTrue(after.contains("    kind: \"同门\""), "未改动的关系行应保留原格式");
        assertTrue(after.contains("首次出现于 [[c0001]]。"), "正文应原样保留");
    }

    @Test
    @DisplayName("关系清空后整块删除，不写成 relations: []")
    void emptyRelationsRemovesBlock(@TempDir Path root) throws Exception {
        BookPaths paths = paths(root);
        Path file = writeSource(paths);

        Entity origin = new EntityCatalogLoader(null).load(paths).byId().get("char-cai-lan");
        Entity noRel = new Entity(origin.id(), origin.type(), origin.title(), origin.aliases(),
                origin.tags(), origin.status(), origin.spoilerLevel(), origin.firstAppear(),
                origin.faction(), origin.portrait(), List.of(), origin.properties(), origin.ai(),
                origin.body());

        new EntityWriter().write(paths, noRel);
        String after = Files.readString(file, StandardCharsets.UTF_8);

        assertFalse(after.contains("relations:"), "空关系不应留下 relations 键");
        assertTrue(after.contains("ai:"), "ai 段必须还在");
    }

    @Test
    @DisplayName("写前在 _review/entity-backup 留一份原样备份")
    void backupBeforeOverwrite(@TempDir Path root) throws Exception {
        BookPaths paths = paths(root);
        writeSource(paths);

        Entity origin = new EntityCatalogLoader(null).load(paths).byId().get("char-cai-lan");
        new EntityWriter().write(paths, origin);

        Path backupDir = paths.review().resolve("entity-backup");
        assertTrue(Files.isDirectory(backupDir));
        try (var stream = Files.list(backupDir)) {
            assertEquals(1, stream.count(), "应恰好留一份备份");
        }
    }

    // ---------------------------------------------------------------- 夹具

    private static BookPaths paths(Path root) {
        return BookPaths.of("test-book", root.resolve("content"), root.resolve("dist"));
    }

    private static Path writeSource(BookPaths paths) throws Exception {
        Path dir = paths.wiki().resolve("characters");
        Files.createDirectories(dir);
        Path file = dir.resolve("char-cai-lan.md");
        Files.writeString(file, SOURCE, StandardCharsets.UTF_8);
        return file;
    }
}

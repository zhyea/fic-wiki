package org.chobit.ficwiki.book;

import org.chobit.ficwiki.config.WikiProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code book.yml} 的解析契约。
 *
 * <p>钉两件事：
 * <ul>
 *   <li>YAML 里是 kebab-case（{@code base-url}），record 里是驼峰 —— 少了命名策略就是
 *       「整份解析失败、静默回落默认值」，页面表现为书名变成 code，极难反推（实测踩过）；</li>
 *   <li>解析失败要带回原因，不能只留一份默认值让人猜。</li>
 * </ul>
 */
class BookMetaLoaderTest {

    private static BookMetaLoader loader() {
        WikiProperties props = new WikiProperties("content", "dist", "/default/", true, false, 7,
                new WikiProperties.Memory("db", false), null);
        return new BookMetaLoader(props);
    }

    private static BookPaths pathsIn(Path root) {
        return new BookPaths("yedaoji", root, root.resolve("chapters"), root.resolve("wiki"),
                root.resolve("_ai"), root.resolve("_review"), root.resolve("dist"));
    }

    @Test
    @DisplayName("kebab-case 键能解析进 record")
    void parsesKebabCase(@TempDir Path tmp) throws IOException {
        Path dir = tmp.resolve("book");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("book.yml"), """
                code: "yedaoji"
                title: "妖刀记"
                author: "默默猴"
                summary: "简介"
                status: "wip"
                source: "D:/zhy/妖刀记.txt"
                volumes:
                  - index: 1
                    title: "第一卷"
                build:
                  base-url: "/repo"
                  publish-chapters: false
                  strict: true
                  min-chapters: 3
                """, StandardCharsets.UTF_8);

        BookMetaLoader.Loaded loaded = loader().load(pathsIn(dir));
        assertNull(loaded.error(), "合法文件不该报解析失败");
        assertEquals("妖刀记", loaded.meta().title());
        assertEquals("wip", loaded.meta().status());
        assertEquals(List.of(new BookMeta.Volume(1, "第一卷")), loaded.meta().volumes());

        BookMeta.Build build = loaded.meta().build();
        assertNotNull(build);
        assertEquals("/repo", build.baseUrl());
        assertFalse(build.publishChapters());
        assertTrue(build.strict());
        assertEquals(3, build.minChapters());
    }

    @Test
    @DisplayName("build 段没写的项落回全局默认")
    void unresolvedEntriesFallBack(@TempDir Path tmp) throws IOException {
        Path dir = tmp.resolve("book");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("book.yml"), """
                code: "yedaoji"
                title: "妖刀记"
                build:
                  min-chapters: 3
                """, StandardCharsets.UTF_8);

        BookMetaLoader loader = loader();
        BookMetaLoader.Loaded loaded = loader.load(pathsIn(dir));
        BookMetaLoader.Build build = loader.resolvedBuild(loaded.meta());

        assertEquals("/default/", build.baseUrl(), "base-url 没写 → 用全局");
        assertTrue(build.publishChapters(), "publish-chapters 没写 → 用全局（这里配成 true）");
    }

    @Test
    @DisplayName("键写错时报解析失败并给原因，不静默")
    void badKeySurfacesError(@TempDir Path tmp) throws IOException {
        Path dir = tmp.resolve("book");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("book.yml"), """
                title: "妖刀记"
                build:
                  baseurl: "/repo"
                """, StandardCharsets.UTF_8);

        BookMetaLoader.Loaded loaded = loader().load(pathsIn(dir));
        assertNotNull(loaded.error(), "拼错的键必须报出来");
        assertTrue(loaded.error().contains("book.yml"), "提示要指明是哪个文件: " + loaded.error());
        assertEquals("yedaoji", loaded.meta().title(), "解析失败时回落到 code 作书名");
    }

    @Test
    @DisplayName("保存后再读，字段原样回来")
    void saveRoundTrip(@TempDir Path tmp) throws IOException {
        Path dir = tmp.resolve("book");
        BookPaths paths = pathsIn(dir);
        BookMeta meta = new BookMeta("yedaoji", "妖刀记", "默默猴", "简介", "draft", "",
                List.of(new BookMeta.Volume(2, "第二卷")),
                new BookMeta.Build("/repo/", true, false, 5));

        BookMetaLoader loader = loader();
        loader.save(paths, meta);
        BookMetaLoader.Loaded loaded = loader.load(paths);

        assertNull(loaded.error());
        assertEquals("妖刀记", loaded.meta().title());
        assertEquals("/repo/", loaded.meta().build().baseUrl());
        assertEquals(5, loaded.meta().build().minChapters());
        assertEquals(List.of(new BookMeta.Volume(2, "第二卷")), loaded.meta().volumes());
    }
}

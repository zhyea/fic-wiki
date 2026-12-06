package org.chobit.ficwiki.workbench;

import org.chobit.ficwiki.config.WikiProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 记忆存储的往返与容错。
 *
 * <p>这一层管的是「人工判定不能丢」：写进去要能读回来，文件坏了不能静默清零。
 */
class FileMemoryStoreTest {

    private static FileMemoryStore storeAt(Path contentDir) {
        WikiProperties props = new WikiProperties(
                contentDir.toString(), "dist", "/", false, true, null, null);
        return new FileMemoryStore(props);
    }

    @Test
    @DisplayName("判定写入后能原样读回")
    void roundTrip(@TempDir Path tmp) throws IOException {
        FileMemoryStore store = storeAt(tmp);

        store.update(m -> {
            m.decidePerson("采蓝", WorkbenchMemory.KEEP, "", "");
            m.decidePerson("阿姊", WorkbenchMemory.DROP, "", "称谓不是人名");
            m.decidePerson("红颜冷剑", WorkbenchMemory.ALIAS, "杜妆怜", "");
            m.decideRelation("杜妆怜|任宜紫|师徒", WorkbenchMemory.CONFIRM, "");
            m.reviewChapter("c0001", true, "前 3 折已过");
        });

        WorkbenchMemory loaded = store.load();
        assertEquals(WorkbenchMemory.KEEP, loaded.person("采蓝").decision());
        assertEquals(WorkbenchMemory.DROP, loaded.person("阿姊").decision());
        assertEquals("杜妆怜", loaded.person("红颜冷剑").aliasOf());
        assertEquals(WorkbenchMemory.CONFIRM, loaded.relation("杜妆怜|任宜紫|师徒").decision());
        assertTrue(loaded.chapter("c0001").reviewed());
        assertEquals("前 3 折已过", loaded.chapter("c0001").note());
    }

    @Test
    @DisplayName("清除判定后条目消失，文件里不留空壳")
    void clearDecision(@TempDir Path tmp) throws IOException {
        FileMemoryStore store = storeAt(tmp);
        store.update(m -> m.decidePerson("碧湖", WorkbenchMemory.KEEP, "", ""));
        assertTrue(store.file().toFile().isFile());

        store.update(m -> m.decidePerson("碧湖", "", "", ""));
        assertNull(store.load().person("碧湖"));
    }

    @Test
    @DisplayName("别名解析只走一跳，不回环")
    void resolveAliasSingleHop(@TempDir Path tmp) throws IOException {
        FileMemoryStore store = storeAt(tmp);
        store.update(m -> {
            m.decidePerson("A", WorkbenchMemory.ALIAS, "B", "");
            m.decidePerson("B", WorkbenchMemory.ALIAS, "A", "");
        });
        WorkbenchMemory memory = store.load();
        assertEquals("B", memory.resolveName("A"));
        assertEquals("A", memory.resolveName("B"));
        assertEquals("C", memory.resolveName("C"));
    }

    @Test
    @DisplayName("别名判定缺目标是错误，不是静默吞掉")
    void aliasRequiresTarget(@TempDir Path tmp) {
        FileMemoryStore store = storeAt(tmp);
        assertThrows(IllegalArgumentException.class,
                () -> store.update(m -> m.decidePerson("红颜冷剑", WorkbenchMemory.ALIAS, "", "")));
    }

    @Test
    @DisplayName("记忆文件损坏时备份原文件并降级为空记忆，不假装无事")
    void corruptFileIsBackedUp(@TempDir Path tmp) throws IOException {
        FileMemoryStore store = storeAt(tmp);
        store.update(m -> m.decidePerson("采蓝", WorkbenchMemory.KEEP, "", ""));

        Files.writeString(store.file(), "- 这不是映射\n:::\n", StandardCharsets.UTF_8);

        WorkbenchMemory memory = store.load();
        assertTrue(memory.getPeople().isEmpty(), "坏文件不能解析出半截记忆");
        assertTrue(Files.isRegularFile(tmp.resolve("_review").resolve("memory.yml.broken")),
                "坏文件必须留一份备份供人工抢救");
    }

    @Test
    @DisplayName("记忆文件带说明头，便于直接开编辑器改")
    void fileCarriesHeader(@TempDir Path tmp) throws IOException {
        FileMemoryStore store = storeAt(tmp);
        store.update(m -> m.decidePerson("采蓝", WorkbenchMemory.KEEP, "", ""));

        String text = Files.readString(store.file(), StandardCharsets.UTF_8);
        assertTrue(text.startsWith("# 工作台记忆"));
        assertTrue(text.contains("采蓝"));
        assertFalse(text.contains("!!"));
    }
}

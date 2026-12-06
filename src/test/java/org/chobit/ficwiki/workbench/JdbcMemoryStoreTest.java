package org.chobit.ficwiki.workbench;

import org.chobit.ficwiki.config.WikiProperties;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.FileSystemResource;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 入库后的记忆：连线到真的 MySQL/MariaDB 上验，不用 H2 顶替。
 *
 * <p>为什么不用内存库：这里要验的恰恰是"建库 → 建表 → upsert → 差异写"这套真实方言行为，
 * H2 的兼容模式会把 SQL 差异掩盖掉，测出来的绿色一文不值。
 *
 * <p>口令从三个地方取，都取不到就跳过（skipped，不是 pass）：
 * {@code -Dficwiki.test.db.password=...} → 环境变量 {@code FIC_WIKI_DB_PASSWORD} →
 * {@code config/local.yml}。库名固定 {@code fic_wiki_test}，不碰正式库。
 */
class JdbcMemoryStoreTest {

    private static final String DB = "fic_wiki_test";

    private static final String JDBC_URL = "jdbc:mysql://127.0.0.1:3306/" + DB
            + "?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&connectTimeout=2000";

    private static JdbcMemoryStore store;

    @BeforeEach
    void requireDatabase() {
        String password = password();
        Assumptions.assumeTrue(password != null,
                "跳过：未提供测试库口令（-Dficwiki.test.db.password / FIC_WIKI_DB_PASSWORD / config/local.yml）");
        if (store == null) {
            WikiProperties.Memory cfg = new WikiProperties.Memory(
                    "db", JDBC_URL, username(), password, false);
            store = new JdbcMemoryStore(cfg, WorkbenchMemory::new);
        }
        // 判可用要放在 if 外面：每个测试方法都要过一遍，否则库中途挂了会变成 ERROR 而不是 skipped
        Assumptions.assumeTrue(store.available(),
                "跳过：连不上 " + DB + " —— " + store.healthMessage());
        clear();
    }

    @AfterAll
    static void cleanUp() {
        // 库不可用时别在收尾再抛一次：那时测试已经 skipped，报错只会误导
        if (store != null && store.available()) {
            clear();
        }
    }

    @Test
    @DisplayName("三类判定写进去能原样读回来")
    void roundTrip() throws IOException {
        store.update(m -> {
            m.decidePerson("采蓝", WorkbenchMemory.KEEP, "", "正名");
            m.decidePerson("小黄缨", WorkbenchMemory.ALIAS, "黄缨", "");
            m.decideRelation("黄缨|采蓝|同门", WorkbenchMemory.CONFIRM, "同门属实");
            m.reviewChapter("c0001", true, "");
        });

        WorkbenchMemory loaded = store.load();
        assertEquals(WorkbenchMemory.KEEP, loaded.person("采蓝").decision());
        assertEquals("正名", loaded.person("采蓝").note());
        assertEquals("黄缨", loaded.person("小黄缨").aliasOf());
        assertEquals(WorkbenchMemory.CONFIRM, loaded.relation("黄缨|采蓝|同门").decision());
        assertTrue(loaded.chapter("c0001").reviewed());
        assertEquals(2, store.counts().people(), "两个人名判定：采蓝 keep、小黄缨 alias");
        assertEquals(1, store.counts().relations());
        assertEquals(1, store.counts().chapters());
    }

    @Test
    @DisplayName("改一条判定不会碰到别的判定")
    void updateOnlyTouchesChangedRow() throws IOException {
        store.update(m -> {
            m.decidePerson("采蓝", WorkbenchMemory.KEEP, "", "");
            m.decidePerson("黄缨", WorkbenchMemory.KEEP, "", "");
        });

        store.update(m -> m.decidePerson("采蓝", WorkbenchMemory.DROP, "", "其实是地名"));

        WorkbenchMemory loaded = store.load();
        assertEquals(WorkbenchMemory.DROP, loaded.person("采蓝").decision());
        assertEquals(WorkbenchMemory.KEEP, loaded.person("黄缨").decision(), "另一条判定不能被连带冲掉");
        assertEquals(2, store.counts().people());
    }

    @Test
    @DisplayName("撤销判定后库里不留空壳")
    void clearedDecisionIsDeleted() throws IOException {
        store.update(m -> m.decidePerson("碧湖", WorkbenchMemory.KEEP, "", ""));
        assertEquals(1, store.counts().people());

        store.update(m -> m.decidePerson("碧湖", "", "", ""));
        assertNull(store.load().person("碧湖"));
        assertEquals(0, store.counts().people());
    }

    @Test
    @DisplayName("save 是整份替换，导入时不会留下上一份的残留")
    void saveReplacesEverything() throws IOException {
        store.update(m -> {
            m.decidePerson("旧人", WorkbenchMemory.KEEP, "", "");
            m.decidePerson("旧关系", WorkbenchMemory.KEEP, "", "");
        });

        WorkbenchMemory fresh = new WorkbenchMemory();
        fresh.decidePerson("新人", WorkbenchMemory.KEEP, "", "");
        store.save(fresh);

        WorkbenchMemory loaded = store.load();
        assertNull(loaded.person("旧人"));
        assertNotNull(loaded.person("新人"));
        assertEquals(1, store.counts().people());
    }

    @Test
    @DisplayName("库表为空时把文件里的判定自动迁一次")
    void autoImportWhenEmpty() {
        WorkbenchMemory fromFile = new WorkbenchMemory();
        fromFile.decidePerson("黄缨", WorkbenchMemory.KEEP, "", "");
        fromFile.decidePerson("他凤目", WorkbenchMemory.DROP, "", "称谓");
        fromFile.decideRelation("黄缨|采蓝|同门", WorkbenchMemory.CONFIRM, "");
        fromFile.reviewChapter("c0001", true, "");

        WikiProperties.Memory cfg = new WikiProperties.Memory(
                "db", JDBC_URL, username(), password(), true);
        JdbcMemoryStore importing = new JdbcMemoryStore(cfg, () -> fromFile);
        assertTrue(importing.available(), "建库建表应当成功: " + importing.healthMessage());

        assertEquals(2, importing.counts().people());
        assertEquals(1, importing.counts().relations());
        assertEquals(1, importing.counts().chapters());
        assertFalse(importing.importedNote().isEmpty(), "迁移结果要能报出来");
        assertNotNull(importing.meta("imported_at"));

        // 第二次启动库已有数据，不会拿文件再覆盖一遍
        JdbcMemoryStore again = new JdbcMemoryStore(cfg, () -> {
            WorkbenchMemory other = new WorkbenchMemory();
            other.decidePerson("别的人", WorkbenchMemory.KEEP, "", "");
            return other;
        });
        assertTrue(again.available());
        assertNull(again.load().person("别的人"), "库非空时不该再自动迁移");
        assertEquals(2, again.counts().people());
    }

    @Test
    @DisplayName("连不上库时：读给空记忆但不假装可用，写直接失败")
    void unavailableIsLoud() {
        WikiProperties.Memory dead = new WikiProperties.Memory(
                "db", "jdbc:mysql://127.0.0.1:1/never?connectTimeout=500",
                "root", "irrelevant", false);
        JdbcMemoryStore broken = new JdbcMemoryStore(dead, WorkbenchMemory::new);

        assertFalse(broken.available());
        assertNotNull(broken.healthMessage());
        assertTrue(broken.load().getPeople().isEmpty());
        assertFalse(broken.exists());
        assertThrows(IOException.class,
                () -> broken.update(m -> m.decidePerson("采蓝", WorkbenchMemory.KEEP, "", "")),
                "写不进去必须报错，不能静默丢判定");
    }

    // ---------------------------------------------------------------- 工具

    private static void clear() {
        if (store == null) {
            return;
        }
        try {
            store.save(new WorkbenchMemory());
        } catch (IOException e) {
            throw new IllegalStateException("清理测试库失败: " + e.getMessage(), e);
        }
    }

    private static String username() {
        String v = System.getProperty("ficwiki.test.db.user");
        return v == null || v.isBlank() ? "root" : v;
    }

    private static String password() {
        String v = System.getProperty("ficwiki.test.db.password");
        if (v != null) {
            return v;
        }
        v = System.getenv("FIC_WIKI_DB_PASSWORD");
        if (v != null) {
            return v;
        }
        return fromLocalConfig();
    }

    /** 与运行期同一份凭据来源，避免测试和手工运行用两个口令。 */
    private static String fromLocalConfig() {
        FileSystemResource resource = new FileSystemResource("config/local.yml");
        if (!resource.exists()) {
            return null;
        }
        try {
            List<PropertySource<?>> sources = new YamlPropertySourceLoader().load("local", resource);
            for (PropertySource<?> source : sources) {
                Object value = source.getProperty("wiki.memory.password");
                if (value != null && !value.toString().isBlank()) {
                    return value.toString();
                }
            }
        } catch (IOException e) {
            return null;
        }
        return null;
    }
}

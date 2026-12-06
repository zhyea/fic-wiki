package org.chobit.ficwiki.wiki;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.apache.ibatis.session.SqlSessionFactory;
import org.chobit.ficwiki.config.WikiProperties;
import org.chobit.ficwiki.model.AiMeta;
import org.chobit.ficwiki.model.Entity;
import org.chobit.ficwiki.model.EntityStatus;
import org.chobit.ficwiki.model.EntityType;
import org.chobit.ficwiki.model.Relation;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.io.IOException;
import java.sql.Connection;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 词条主存储：连线到真的 MySQL/MariaDB 上验，不用 H2 顶替。
 *
 * <p>要验的恰恰是方言行为 —— upsert 语义、关系整块重写、JSON 列的往返、book_code 隔离。
 * H2 的兼容模式会把这些差异抹平，测出来的绿色一文不值。
 *
 * <p>建表直接执行 {@code db/schema.sql}：与生产同一份脚本，mapper 的列一旦和它对不上，
 * 这里先红，而不是等 studio 打开才 500。
 *
 * <p>口令取 {@code -Dficwiki.test.db.password} 或 {@code FIC_WIKI_DB_PASSWORD}，都取不到就跳过
 * （skipped，不是 pass）。库名固定 {@code fic_wiki_test}，不碰正式库。
 */
class MybatisEntityStoreTest {

    private static final String DB = "fic_wiki_test";

    private static final String BOOK = "test-book";

    private static final String OTHER = "other-book";

    private static final String JDBC_URL = "jdbc:mysql://127.0.0.1:3306/" + DB
            + "?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8"
            + "&serverTimezone=Asia/Shanghai&connectTimeout=2000";

    private static HikariDataSource dataSource;
    private static SqlSessionTemplate sqlSession;
    private static EntityStore store;

    @BeforeEach
    void requireDatabase() throws Exception {
        String password = password();
        Assumptions.assumeTrue(password != null,
                "跳过：未提供测试库口令（-Dficwiki.test.db.password / FIC_WIKI_DB_PASSWORD）");
        if (store == null) {
            buildInfrastructure(password);
        }
        Assumptions.assumeTrue(store.enabled(), "跳过：库不可用");
        clear();
    }

    @AfterAll
    static void cleanUp() {
        try {
            if (store != null) {
                clear();
            }
        } catch (RuntimeException ignored) {
            // 库已不可用时别在收尾再抛一次：那时测试已经 skipped，报错只会误导
        } finally {
            if (dataSource != null) {
                dataSource.close();
                dataSource = null;
                store = null;
            }
        }
    }

    @Test
    @DisplayName("全字段往返：别名、标签、属性、AI 元数据、正文都不丢")
    void roundTripPreservesEverything() throws IOException {
        Entity e = new Entity("char-cai-lan", EntityType.CHARACTER, "采蓝",
                List.of("蓝妹", "阿蓝"), List.of("婢女"), EntityStatus.PUBLISHED, 2,
                "c0001", "碧湖", "portrait/cai-lan.png",
                List.of(new Relation("char-huang-ying", "同门", "同为婢女",
                        List.of("c0003", "c0007"), "采蓝双脚颤得无法行走，黄缨搀她离开。")),
                Map.of("age", 17, "note", "带「引号」也算属性值"),
                new AiMeta("gpt-oss:20b", "17052f91a42e", "2026-12-05T11:53:30+08:00", 0.87, true),
                "## 出处\n\n首次出现于 [[c0001]]。");

        store.save(BOOK, e, EntityStore.SOURCE_EDIT);

        List<Entity> loaded = store.loadAll(BOOK);
        assertEquals(1, loaded.size());
        Entity r = loaded.get(0);
        assertEquals("char-cai-lan", r.id());
        assertEquals(EntityType.CHARACTER, r.type());
        assertEquals("采蓝", r.title());
        assertEquals(List.of("蓝妹", "阿蓝"), r.aliases());
        assertEquals(List.of("婢女"), r.tags());
        assertEquals(EntityStatus.PUBLISHED, r.status());
        assertEquals(2, r.spoilerLevel());
        assertEquals("c0001", r.firstAppear());
        assertEquals("碧湖", r.faction());
        assertEquals("portrait/cai-lan.png", r.portrait());
        assertEquals("## 出处\n\n首次出现于 [[c0001]]。", r.body());

        assertEquals(1, r.relations().size());
        Relation rel = r.relations().get(0);
        assertEquals("char-huang-ying", rel.target());
        assertEquals("同门", rel.kind());
        assertEquals("同为婢女", rel.note());
        assertEquals(List.of("c0003", "c0007"), rel.sourceRefs());
        assertEquals("采蓝双脚颤得无法行走，黄缨搀她离开。", rel.quote());

        assertEquals(17, r.properties().get("age"), "properties 里的数字不该被写成字符串");
        assertEquals("带「引号」也算属性值", r.properties().get("note"), "JSON 列要能扛住引号");

        assertNotNull(r.ai());
        assertEquals("gpt-oss:20b", r.ai().model());
        assertEquals(0.87, r.ai().confidence());
        assertTrue(r.ai().reviewed());
    }

    @Test
    @DisplayName("重复保存是覆盖不是追加，关系整块换掉不留残行")
    void saveReplacesRelationsWholesale() throws IOException {
        Entity v1 = entity("char-cai-lan", "采蓝", List.of(
                new Relation("char-a", "同门", "", List.of("c0001"), "引文一"),
                new Relation("char-b", "敌对", "", List.of("c0002"), "引文二")));
        store.save(BOOK, v1, EntityStore.SOURCE_MERGE);
        assertEquals(1, store.count(BOOK));

        Entity v2 = entity("char-cai-lan", "采蓝（改）", List.of(
                new Relation("char-c", "盟友", "", List.of("c0003"), "引文三")));
        store.save(BOOK, v2, EntityStore.SOURCE_EDIT);

        assertEquals(1, store.count(BOOK), "同 id 保存必须 upsert，不能多一行");
        Entity r = store.loadAll(BOOK).get(0);
        assertEquals("采蓝（改）", r.title());
        assertEquals(1, r.relations().size(), "旧的两条关系必须被清掉");
        assertEquals("char-c", r.relations().get(0).target());
    }

    @Test
    @DisplayName("source 记下了这一行最后被谁写过")
    void sourceIsTracked() throws IOException {
        store.save(BOOK, entity("char-a", "甲", List.of()), EntityStore.SOURCE_MERGE);
        store.save(BOOK, entity("char-b", "乙", List.of()), EntityStore.SOURCE_IMPORT);
        store.save(BOOK, entity("char-c", "丙", List.of()), EntityStore.SOURCE_EDIT);

        Map<String, String> sources = store.sourceOf(BOOK);
        assertEquals(EntityStore.SOURCE_MERGE, sources.get("char-a"));
        assertEquals(EntityStore.SOURCE_IMPORT, sources.get("char-b"));
        assertEquals(EntityStore.SOURCE_EDIT, sources.get("char-c"));
    }

    @Test
    @DisplayName("删词条连带删关系，不留孤儿行")
    void deleteRemovesRelationsToo() throws IOException {
        store.save(BOOK, entity("char-a", "甲", List.of(
                new Relation("char-b", "同门", "", List.of("c0001"), "引文"))), EntityStore.SOURCE_EDIT);

        assertTrue(store.delete(BOOK, "char-a"));
        assertEquals(0, store.count(BOOK));
        assertFalse(store.delete(BOOK, "char-a"), "第二次删应当返回 false 而不是报错");

        Entity again = entity("char-a", "甲", List.of());
        store.save(BOOK, again, EntityStore.SOURCE_EDIT);
        assertTrue(store.loadAll(BOOK).get(0).relations().isEmpty(), "关系行必须随主行一起清掉");
    }

    @Test
    @DisplayName("两本书的词条互不可见（book_code 隔离）")
    void booksAreIsolated() throws IOException {
        store.save(BOOK, entity("char-a", "甲书的人", List.of()), EntityStore.SOURCE_EDIT);
        store.save(OTHER, entity("char-a", "乙书的人", List.of()), EntityStore.SOURCE_EDIT);

        assertEquals("甲书的人", store.loadAll(BOOK).get(0).title());
        assertEquals("乙书的人", store.loadAll(OTHER).get(0).title());
        assertEquals(1, store.count(BOOK));
        assertEquals(1, store.count(OTHER));

        store.delete(BOOK, "char-a");
        assertEquals(0, store.count(BOOK));
        assertEquals(1, store.count(OTHER), "删这本书不该动那本书");
    }

    @Test
    @DisplayName("脏 type / status 不拖垮整页：回退成未分类 + draft")
    void dirtyEnumsDegradeInsteadOfThrowing() {
        sqlSession.getMapper(EntityMapper.class).upsert(BOOK, "char-weird", "no-such-type", "怪物",
                "[]", "[]", "no-such-status", 0, null, null, null, null, null, "正文",
                EntityStore.SOURCE_IMPORT);

        List<Entity> loaded = store.loadAll(BOOK);
        assertEquals(1, loaded.size());
        assertNull(loaded.get(0).type(), "未知类型按未分类处理，不能抛异常");
        assertEquals(EntityStatus.DRAFT, loaded.get(0).status());
        assertEquals("正文", loaded.get(0).body());
    }

    @Test
    @DisplayName("空关系与空集合写进去读出来还是空的，不是 null")
    void emptyCollectionsStayEmpty() throws IOException {
        store.save(BOOK, new Entity("char-a", EntityType.CHARACTER, "甲", List.of(), List.of(),
                EntityStatus.DRAFT, 0, null, null, null, List.of(), Map.of(), null, ""),
                EntityStore.SOURCE_EDIT);

        Entity r = store.loadAll(BOOK).get(0);
        assertNotNull(r.aliases());
        assertTrue(r.aliases().isEmpty());
        assertTrue(r.tags().isEmpty());
        assertTrue(r.relations().isEmpty());
        assertTrue(r.properties().isEmpty());
        assertNull(r.ai());
    }

    // ---------------------------------------------------------------- 夹具

    private static Entity entity(String id, String title, List<Relation> relations) {
        return new Entity(id, EntityType.CHARACTER, title, List.of(), List.of(),
                EntityStatus.DRAFT, 0, "c0001", null, null, relations, Map.of(), null, "正文");
    }

    private static void buildInfrastructure(String password) throws Exception {
        HikariConfig cfg = new HikariConfig();
        cfg.setJdbcUrl(JDBC_URL);
        cfg.setUsername(username());
        cfg.setPassword(password);
        cfg.setMaximumPoolSize(2);
        dataSource = new HikariDataSource(cfg);

        try (Connection conn = dataSource.getConnection()) {
            ScriptUtils.executeSqlScript(conn, new ClassPathResource("db/schema.sql"));
        }
        SqlSessionFactoryBean bean = new SqlSessionFactoryBean();
        bean.setDataSource(dataSource);
        SqlSessionFactory factory = bean.getObject();
        factory.getConfiguration().addMapper(EntityMapper.class);

        sqlSession = new SqlSessionTemplate(factory);
        store = new EntityStore(props(), sqlSession, new DataSourceTransactionManager(dataSource));
    }

    private static WikiProperties props() {
        return new WikiProperties("content", "dist", "http://127.0.0.1",
                false, true, 2,
                new WikiProperties.Memory("db", false),
                new WikiProperties.Ollama("http://127.0.0.1:11434", "gpt-oss:20b",
                        8192, 0.1, 2000, 1800, "20m", 900));
    }

    private static void clear() {
        for (String book : List.of(BOOK, OTHER)) {
            for (Entity e : store.loadAll(book)) {
                try {
                    store.delete(book, e.id());
                } catch (IOException ex) {
                    throw new IllegalStateException("清理测试库失败: " + ex.getMessage(), ex);
                }
            }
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
        return System.getenv("FIC_WIKI_DB_PASSWORD");
    }
}

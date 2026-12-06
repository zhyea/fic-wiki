package org.chobit.ficwiki.workbench;

import org.chobit.ficwiki.workbench.db.MemoryChapterMapper;
import org.chobit.ficwiki.workbench.db.MemoryMetaMapper;
import org.chobit.ficwiki.workbench.db.MemoryPersonMapper;
import org.chobit.ficwiki.workbench.db.MemoryRelationMapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.transaction.support.TransactionTemplate;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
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
 * <p>为什么不用内存库：这里要验的恰恰是「建表 → upsert → 差异写 → 按 book_code 隔离」这套真实方言行为，
 * H2 的兼容模式会把 SQL 差异掩盖掉，测出来的绿色一文不值。
 *
 * <p>建表直接执行 {@code db/schema.sql} —— 与生产同一份脚本。脚本一旦和 mapper 的列对不上，
 * 这个测试会先红，而不是等到运行时。
 *
 * <p>口令从三个地方取，都取不到就跳过（skipped，不是 pass）：
 * {@code -Dficwiki.test.db.password=...} → 环境变量 {@code FIC_WIKI_DB_PASSWORD} →
 * {@code config/local.yml}。库名固定 {@code fic_wiki_test}，不碰正式库。
 */
class MybatisMemoryStoreTest {

    private static final String DB = "fic_wiki_test";

    private static final String BOOK = "test-book";

    private static final String JDBC_URL = "jdbc:mysql://127.0.0.1:3306/" + DB
            + "?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8"
            + "&serverTimezone=Asia/Shanghai&connectTimeout=2000";

    private static HikariDataSource dataSource;
    private static SqlSessionTemplate sqlSession;
    private static TransactionTemplate tx;
    private static MybatisMemoryStore store;

    @BeforeEach
    void requireDatabase() throws Exception {
        String password = password();
        Assumptions.assumeTrue(password != null,
                "跳过：未提供测试库口令（-Dficwiki.test.db.password / FIC_WIKI_DB_PASSWORD / config/local.yml）");
        if (store == null) {
            buildInfrastructure(password);
        }
        // 判可用要放在 if 外面：每个测试方法都要过一遍，否则库中途挂了会变成 ERROR 而不是 skipped
        Assumptions.assumeTrue(store.available(),
                "跳过：连不上 " + DB + " —— " + store.healthMessage());
        clear();
    }

    @AfterAll
    static void cleanUp() {
        // 库不可用时别在收尾再抛一次：那时测试已经 skipped，报错只会误导
        try {
            if (store != null && store.available()) {
                clear();
            }
        } finally {
            if (dataSource != null) {
                dataSource.close();
                dataSource = null;
                store = null;
            }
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
    @DisplayName("两本书的判定互不可见（book_code 隔离）")
    void booksAreIsolated() throws IOException {
        MybatisMemoryStore other = new MybatisMemoryStore("another-book", sqlSession, tx,
                false, WorkbenchMemory::new, "测试库 fic_wiki_test");
        try {
            store.update(m -> m.decidePerson("采蓝", WorkbenchMemory.KEEP, "", ""));
            other.update(m -> m.decidePerson("采蓝", WorkbenchMemory.DROP, "", "同名不同书"));

            assertEquals(WorkbenchMemory.KEEP, store.load().person("采蓝").decision(),
                    "另一本书的 drop 不该串过来");
            assertEquals(WorkbenchMemory.DROP, other.load().person("采蓝").decision());

            other.save(new WorkbenchMemory());
            assertEquals(1, store.counts().people(), "清空另一本书不该影响这本书");
        } finally {
            other.save(new WorkbenchMemory());
        }
    }

    @Test
    @DisplayName("库表为空时把文件里的判定自动迁一次")
    void autoImportWhenEmpty() throws IOException {
        WorkbenchMemory fromFile = new WorkbenchMemory();
        fromFile.decidePerson("黄缨", WorkbenchMemory.KEEP, "", "");
        fromFile.decidePerson("他凤目", WorkbenchMemory.DROP, "", "称谓");
        fromFile.decideRelation("黄缨|采蓝|同门", WorkbenchMemory.CONFIRM, "");
        fromFile.reviewChapter("c0001", true, "");

        MybatisMemoryStore importing = new MybatisMemoryStore(BOOK, sqlSession, tx,
                true, () -> fromFile, "测试库 fic_wiki_test");
        assertTrue(importing.available(), "建表与探测应当成功: " + importing.healthMessage());

        assertEquals(2, importing.counts().people());
        assertEquals(1, importing.counts().relations());
        assertEquals(1, importing.counts().chapters());
        assertFalse(importing.importedNote().isEmpty(), "迁移结果要能报出来");
        assertNotNull(importing.meta("imported_at"));

        // 第二次启动库已有数据，不会拿文件再覆盖一遍
        MybatisMemoryStore again = new MybatisMemoryStore(BOOK, sqlSession, tx,
                true, () -> {
                    WorkbenchMemory other = new WorkbenchMemory();
                    other.decidePerson("别的人", WorkbenchMemory.KEEP, "", "");
                    return other;
                }, "测试库 fic_wiki_test");
        assertTrue(again.available());
        assertNull(again.load().person("别的人"), "库非空时不该再自动迁移");
        assertEquals(2, again.counts().people());
    }

    @Test
    @DisplayName("连不上库时：读给空记忆但不假装可用，写直接失败")
    void unavailableIsLoud() {
        HikariConfig dead = new HikariConfig();
        dead.setJdbcUrl("jdbc:mysql://127.0.0.1:1/never?connectTimeout=500");
        dead.setUsername("root");
        dead.setPassword("irrelevant");
        dead.setInitializationFailTimeout(-1);   // 建池不预先连，交给首次查询报错
        // 不设 connection-timeout 就是 Hikari 默认的 30s：这里 5 次取连接会白等 150s。
        // 生产 application.yml 里是 3000，这里取更短的值只为把测试跑快。
        dead.setConnectionTimeout(500);
        dead.setValidationTimeout(300);
        dead.setMaximumPoolSize(1);
        try (HikariDataSource deadDs = new HikariDataSource(dead)) {
            SqlSessionFactory factory;
            try {
                SqlSessionFactoryBean bean = new SqlSessionFactoryBean();
                bean.setDataSource(deadDs);
                factory = bean.getObject();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            registerMappers(factory);
            MybatisMemoryStore broken = new MybatisMemoryStore(BOOK,
                    new SqlSessionTemplate(factory),
                    new TransactionTemplate(new DataSourceTransactionManager(deadDs)),
                    false, WorkbenchMemory::new, "死库");

            assertFalse(broken.available());
            assertNotNull(broken.healthMessage());
            assertTrue(broken.load().getPeople().isEmpty());
            assertFalse(broken.exists());
            assertThrows(IOException.class,
                    () -> broken.update(m -> m.decidePerson("采蓝", WorkbenchMemory.KEEP, "", "")),
                    "写不进去必须报错，不能静默丢判定");
        }
    }

    // ---------------------------------------------------------------- 工具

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
        registerMappers(factory);

        sqlSession = new SqlSessionTemplate(factory);
        tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        store = new MybatisMemoryStore(BOOK, sqlSession, tx, false, WorkbenchMemory::new,
                "测试库 " + DB);
    }

    /** 注解式 mapper 只要登记进 Configuration 就能用，不需要 XML。 */
    private static void registerMappers(SqlSessionFactory factory) {
        factory.getConfiguration().addMapper(MemoryPersonMapper.class);
        factory.getConfiguration().addMapper(MemoryRelationMapper.class);
        factory.getConfiguration().addMapper(MemoryChapterMapper.class);
        factory.getConfiguration().addMapper(MemoryMetaMapper.class);
    }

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
                Object value = source.getProperty("spring.datasource.password");
                if (value != null && !value.toString().isBlank()) {
                    return value.toString();
                }
            }
        } catch (IOException | RuntimeException e) {
            return null;
        }
        return null;
    }
}

package org.chobit.ficwiki.workbench;

import org.chobit.ficwiki.config.WikiProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 记忆的数据库实现：人工判定落 MySQL/MariaDB，{@code content/} 仍是内容唯一真源。
 *
 * <p><b>只存判定</b>：词条正文、出处、AI 产物都不进库 —— 那些是 {@code content/} 的事，
 * 库这一层只管「人看过之后怎么裁」。所以三张表分别是人 / 关系 / 章节，
 * 键就是记忆原来的键（名字、{@code from|to|kind}、章节 id），迁移时不需要任何映射。
 *
 * <p><b>为什么不给整份快照存一列 JSON</b>：那样等于把文件搬进库里，查不了、改不了、
 * 并发点判定还得整份覆盖；拆成行之后每次点判定只动一行，也能直接从 SQL 里看出裁了多少。
 *
 * <p><b>不可用怎么办</b>：启动不做任何连接（建表与迁移放在第一次真正用到时），
 * 连不上就 {@code available()=false} + 人话原因，读返回空记忆（页面挂告警），
 * 写一律抛 {@link IOException} —— 绝不假装写成功。失败后 10 秒内重试会直接返回上次的错误，
 * 免得数据库没开时每次刷新页面都卡满 JDBC 连接超时。
 */
public class JdbcMemoryStore implements MemoryRepository {

    private static final Logger log = LoggerFactory.getLogger(JdbcMemoryStore.class);

    private static final int RETRY_BACKOFF_MILLIS = 10_000;

    private static final List<String> DDL = List.of(
            """
            create table if not exists memory_person (
              name      varchar(128) not null,
              decision  varchar(16)  not null,
              alias_of  varchar(128) not null default '',
              note      varchar(255) not null default '',
              updated_at datetime not null default current_timestamp on update current_timestamp,
              primary key (name)
            ) engine=InnoDB default charset=utf8mb4""",
            """
            create table if not exists memory_relation (
              relation_key varchar(384) not null,
              decision     varchar(16)  not null,
              note         varchar(255) not null default '',
              updated_at   datetime not null default current_timestamp on update current_timestamp,
              primary key (relation_key)
            ) engine=InnoDB default charset=utf8mb4""",
            """
            create table if not exists memory_chapter (
              chapter_id varchar(32)  not null,
              reviewed   tinyint(1)   not null default 0,
              note       varchar(255) not null default '',
              updated_at datetime not null default current_timestamp on update current_timestamp,
              primary key (chapter_id)
            ) engine=InnoDB default charset=utf8mb4""",
            """
            create table if not exists memory_meta (
              k          varchar(64)  not null,
              v          varchar(255) not null default '',
              updated_at datetime not null default current_timestamp on update current_timestamp,
              primary key (k)
            ) engine=InnoDB default charset=utf8mb4""");

    private final WikiProperties.Memory cfg;
    private final Supplier<WorkbenchMemory> fileLoader;
    private final ReentrantLock lock = new ReentrantLock();

    private volatile boolean ready;
    private volatile String error;
    private volatile long nextAttemptAt;
    private volatile JdbcTemplate jdbc;
    private volatile TransactionTemplate tx;
    private volatile String importedNote = "";

    public JdbcMemoryStore(WikiProperties.Memory cfg, Supplier<WorkbenchMemory> fileLoader) {
        this.cfg = Objects.requireNonNull(cfg, "wiki.memory 未配置");
        this.fileLoader = Objects.requireNonNull(fileLoader, "fileLoader");
    }

    // ---------------------------------------------------------------- 生命周期

    /**
     * 首次用到时才建库建表并做一次性迁移。
     *
     * <p>不做在构造或 {@code @PostConstruct} 里：{@code check}/{@code build} 根本不需要记忆库，
     * 不该因为库没开就连启动都失败。
     */
    private void ensureReady() {
        if (ready) {
            return;
        }
        lock.lock();
        try {
            if (ready) {
                return;
            }
            long now = System.currentTimeMillis();
            if (error != null && now < nextAttemptAt) {
                return;
            }
            try {
                openConnection();
                for (String ddl : DDL) {
                    jdbc.execute(ddl);
                }
                this.error = null;
                this.ready = true;
                autoImportIfEmpty();
            } catch (RuntimeException e) {
                this.ready = false;
                this.error = rootMessage(e) + hint(e);
                this.nextAttemptAt = now + RETRY_BACKOFF_MILLIS;
                log.error("记忆库不可用（{}）: {}", describe(), error);
            }
        } finally {
            lock.unlock();
        }
    }

    private void openConnection() {
        String database = cfg.database();
        if (database.isBlank()) {
            throw new IllegalStateException("wiki.memory.jdbc-url 里没有库名，例如 ...:3306/fic_wiki?params");
        }
        if (!database.matches("[A-Za-z0-9_]+")) {
            throw new IllegalStateException("库名只允许字母数字下划线: " + database);
        }
        DriverManagerDataSource server = new DriverManagerDataSource(cfg.serverUrl(), cfg.username(), cfg.password());
        new JdbcTemplate(server).execute("create database if not exists `" + database
                + "` default character set utf8mb4");

        DriverManagerDataSource schema = new DriverManagerDataSource(cfg.jdbcUrl(), cfg.username(), cfg.password());
        this.jdbc = new JdbcTemplate(schema);
        this.tx = new TransactionTemplate(new DataSourceTransactionManager(schema));
    }

    /**
     * 首次启动自动迁移：库是空的、YAML 有内容 → 把 YAML 灌进库，之后库就是权威副本。
     *
     * <p>只在库「三张表全空」时做，且只做一次（迁移完库里有数据，条件不再成立），
     * 所以不会把后来手工导出又改过的 YAML 悄悄覆盖回来。
     */
    private void autoImportIfEmpty() {
        if (!cfg.autoImport() || total() > 0) {
            return;
        }
        WorkbenchMemory fromFile;
        try {
            fromFile = fileLoader.get();
        } catch (RuntimeException e) {
            log.warn("读取 memory.yml 失败，跳过首次迁移: {}", e.getMessage());
            return;
        }
        if (fromFile == null || isEmpty(fromFile)) {
            return;
        }
        int[] counts = write(fromFile);
        importedNote = "%d 人 / %d 关系 / %d 章".formatted(counts[0], counts[1], counts[2]);
        log.info("记忆库为空，已从 content/_review/memory.yml 迁入 {}", importedNote);
    }

    // ---------------------------------------------------------------- 读

    @Override
    public WorkbenchMemory load() {
        ensureReady();
        if (!ready) {
            return new WorkbenchMemory();
        }
        try {
            return read();
        } catch (DataAccessException e) {
            this.ready = false;
            this.error = rootMessage(e);
            this.nextAttemptAt = System.currentTimeMillis() + RETRY_BACKOFF_MILLIS;
            log.error("读取记忆库失败: {}", error);
            return new WorkbenchMemory();
        }
    }

    private WorkbenchMemory read() {
        WorkbenchMemory memory = new WorkbenchMemory();

        jdbc.query("select name, decision, alias_of, note from memory_person", rs -> {
            String name = rs.getString("name");
            String decision = rs.getString("decision");
            String aliasOf = rs.getString("alias_of");
            String note = rs.getString("note");
            try {
                memory.decidePerson(name, decision, aliasOf, note);
            } catch (IllegalArgumentException e) {
                log.warn("库里有一条读不懂的人物判定，已跳过: {} / {} / {}（{}）", name, decision, aliasOf, e.getMessage());
            }
        });

        jdbc.query("select relation_key, decision, note from memory_relation", rs -> {
            String key = rs.getString("relation_key");
            String decision = rs.getString("decision");
            String note = rs.getString("note");
            try {
                memory.decideRelation(key, decision, note);
            } catch (IllegalArgumentException e) {
                log.warn("库里有一条读不懂的关系判定，已跳过: {} / {}（{}）", key, decision, e.getMessage());
            }
        });

        jdbc.query("select chapter_id, reviewed, note from memory_chapter", rs -> {
            memory.reviewChapter(rs.getString("chapter_id"), rs.getBoolean("reviewed"), rs.getString("note"));
        });

        return memory;
    }

    // ---------------------------------------------------------------- 写

    /**
     * 读-改-写：先读出整份记忆，交给调用方改，再按差异只动变了的行。
     *
     * <p>差异写而不是整表删了重插：{@code updated_at} 才有意义（能看出这条判定什么时候落的），
     * 并发点两个人名也不会互相覆盖成同一份快照。
     */
    @Override
    public WorkbenchMemory update(Consumer<WorkbenchMemory> mutation) throws IOException {
        ensureReady();
        requireReady();
        lock.lock();
        try {
            WorkbenchMemory before = read();
            WorkbenchMemory working = copyOf(before);
            mutation.accept(working);
            applyDiff(before, working);
            return working;
        } catch (DataAccessException e) {
            throw new IOException("写记忆库失败: " + rootMessage(e), e);
        } finally {
            lock.unlock();
        }
    }

    /** 整份替换：迁移导入与恢复用。 */
    @Override
    public void save(WorkbenchMemory memory) throws IOException {
        ensureReady();
        requireReady();
        write(memory);
    }

    private int[] write(WorkbenchMemory memory) {
        int[] counts = {memory.getPeople().size(), memory.getRelations().size(), memory.getChapters().size()};
        try {
            tx.executeWithoutResult(status -> {
                jdbc.update("delete from memory_person");
                jdbc.update("delete from memory_relation");
                jdbc.update("delete from memory_chapter");
                for (Map.Entry<String, WorkbenchMemory.PersonDecision> e : memory.getPeople().entrySet()) {
                    insertPerson(e.getKey(), e.getValue());
                }
                for (Map.Entry<String, WorkbenchMemory.RelationDecision> e : memory.getRelations().entrySet()) {
                    insertRelation(e.getKey(), e.getValue());
                }
                for (Map.Entry<String, WorkbenchMemory.ChapterReview> e : memory.getChapters().entrySet()) {
                    insertChapter(e.getKey(), e.getValue());
                }
                jdbc.update("insert into memory_meta(k, v) values('imported_at', now()) "
                        + "on duplicate key update v = values(v)");
            });
        } catch (RuntimeException e) {
            log.error("整份写库失败，事务已回滚: {}", rootMessage(e));
            throw e;
        }
        return counts;
    }

    private void applyDiff(WorkbenchMemory before, WorkbenchMemory after) {
        List<Runnable> ops = new ArrayList<>();

        for (Map.Entry<String, WorkbenchMemory.PersonDecision> e : after.getPeople().entrySet()) {
            if (!e.getValue().equals(before.getPeople().get(e.getKey()))) {
                ops.add(() -> insertPerson(e.getKey(), e.getValue()));
            }
        }
        before.getPeople().keySet().stream()
                .filter(k -> !after.getPeople().containsKey(k))
                .forEach(k -> ops.add(() -> jdbc.update("delete from memory_person where name = ?", k)));

        for (Map.Entry<String, WorkbenchMemory.RelationDecision> e : after.getRelations().entrySet()) {
            if (!e.getValue().equals(before.getRelations().get(e.getKey()))) {
                ops.add(() -> insertRelation(e.getKey(), e.getValue()));
            }
        }
        before.getRelations().keySet().stream()
                .filter(k -> !after.getRelations().containsKey(k))
                .forEach(k -> ops.add(() -> jdbc.update("delete from memory_relation where relation_key = ?", k)));

        for (Map.Entry<String, WorkbenchMemory.ChapterReview> e : after.getChapters().entrySet()) {
            if (!e.getValue().equals(before.getChapters().get(e.getKey()))) {
                ops.add(() -> insertChapter(e.getKey(), e.getValue()));
            }
        }
        before.getChapters().keySet().stream()
                .filter(k -> !after.getChapters().containsKey(k))
                .forEach(k -> ops.add(() -> jdbc.update("delete from memory_chapter where chapter_id = ?", k)));

        if (ops.isEmpty()) {
            return;
        }
        tx.executeWithoutResult(status -> ops.forEach(Runnable::run));
    }

    private void insertPerson(String name, WorkbenchMemory.PersonDecision d) {
        jdbc.update("insert into memory_person(name, decision, alias_of, note) values(?, ?, ?, ?) "
                        + "on duplicate key update decision = values(decision), alias_of = values(alias_of), "
                        + "note = values(note)",
                name, d.decision(), nullSafe(d.aliasOf()), nullSafe(d.note()));
    }

    private void insertRelation(String key, WorkbenchMemory.RelationDecision d) {
        jdbc.update("insert into memory_relation(relation_key, decision, note) values(?, ?, ?) "
                        + "on duplicate key update decision = values(decision), note = values(note)",
                key, d.decision(), nullSafe(d.note()));
    }

    private void insertChapter(String id, WorkbenchMemory.ChapterReview c) {
        jdbc.update("insert into memory_chapter(chapter_id, reviewed, note) values(?, ?, ?) "
                        + "on duplicate key update reviewed = values(reviewed), note = values(note)",
                id, c.reviewed() ? 1 : 0, nullSafe(c.note()));
    }

    private void requireReady() throws IOException {
        if (!ready) {
            throw new IOException("记忆库不可用: " + (error == null ? "未知原因" : error));
        }
    }

    // ---------------------------------------------------------------- 状态

    @Override
    public boolean exists() {
        ensureReady();
        return ready && total() > 0;
    }

    @Override
    public Instant lastModified() {
        ensureReady();
        if (!ready) {
            return null;
        }
        try {
            Timestamp ts = jdbc.queryForObject(
                    "select max(t) from ("
                            + "select max(updated_at) t from memory_person "
                            + "union all select max(updated_at) from memory_relation "
                            + "union all select max(updated_at) from memory_chapter) x",
                    Timestamp.class);
            return ts == null ? null : ts.toInstant();
        } catch (DataAccessException e) {
            return null;
        }
    }

    @Override
    public String describe() {
        return "数据库 " + cfg.database() + "（" + cfg.host() + "）· memory_person / memory_relation / memory_chapter";
    }

    @Override
    public boolean available() {
        ensureReady();
        return ready;
    }

    @Override
    public String healthMessage() {
        ensureReady();
        return ready ? null : error;
    }

    /** 库里现有多少条判定：人 / 关系 / 章。 */
    public Counts counts() {
        ensureReady();
        if (!ready) {
            return new Counts(0, 0, 0);
        }
        try {
            return new Counts(count("memory_person"), count("memory_relation"), count("memory_chapter"));
        } catch (DataAccessException e) {
            return new Counts(0, 0, 0);
        }
    }

    /** 首次自动迁移的结果说明；没迁过为空串。 */
    public String importedNote() {
        return importedNote;
    }

    public String meta(String key) {
        ensureReady();
        if (!ready) {
            return null;
        }
        List<String> values = jdbc.queryForList("select v from memory_meta where k = ?", String.class, key);
        return values.isEmpty() ? null : values.get(0);
    }

    public record Counts(int people, int relations, int chapters) {

        public int total() {
            return people + relations + chapters;
        }
    }

    private int total() {
        return count("memory_person") + count("memory_relation") + count("memory_chapter");
    }

    private int count(String table) {
        Integer n = jdbc.queryForObject("select count(*) from " + table, Integer.class);
        return n == null ? 0 : n;
    }

    // ---------------------------------------------------------------- 工具

    private static WorkbenchMemory copyOf(WorkbenchMemory m) {
        WorkbenchMemory copy = new WorkbenchMemory();
        copy.setPeople(new LinkedHashMap<>(m.getPeople()));
        copy.setRelations(new LinkedHashMap<>(m.getRelations()));
        copy.setChapters(new LinkedHashMap<>(m.getChapters()));
        return copy;
    }

    private static boolean isEmpty(WorkbenchMemory m) {
        return m.getPeople().isEmpty() && m.getRelations().isEmpty() && m.getChapters().isEmpty();
    }

    private static String nullSafe(String v) {
        return v == null ? "" : v;
    }

    /** 常见失败给一句怎么做，别让人对着 "Communications link failure" 猜。 */
    private static String hint(Throwable e) {
        for (Throwable c = e; c != null; c = c.getCause() == null || c.getCause() == c ? null : c.getCause()) {
            if (c instanceof SQLException se) {
                return switch (se.getErrorCode()) {
                    case 1045 -> "（账号或口令不对：改 config/local.yml，或设环境变量 FIC_WIKI_DB_PASSWORD）";
                    case 1049 -> "（库不存在且当前账号无权建库：用有建库权限的账号）";
                    default -> "";
                };
            }
        }
        return "";
    }

    private static String rootMessage(Throwable e) {
        Throwable cur = e;
        while (cur.getCause() != null && cur.getCause() != cur) {
            cur = cur.getCause();
        }
        String msg = cur.getMessage() == null ? cur.getClass().getSimpleName() : cur.getMessage();
        return msg.replaceAll("\\s+", " ").strip();
    }
}

package org.chobit.ficwiki.workbench;

import org.chobit.ficwiki.workbench.db.ChapterRow;
import org.chobit.ficwiki.workbench.db.MemoryChapterMapper;
import org.chobit.ficwiki.workbench.db.MemoryMetaMapper;
import org.chobit.ficwiki.workbench.db.MemoryPersonMapper;
import org.chobit.ficwiki.workbench.db.MemoryRelationMapper;
import org.chobit.ficwiki.workbench.db.PersonRow;
import org.chobit.ficwiki.workbench.db.RelationRow;
import org.mybatis.spring.SqlSessionTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 记忆的数据库实现（MyBatis）：人工判定落 MySQL/MariaDB，按 {@code book_code} 隔离。
 *
 * <p>只存判定 —— 词条正文、出处、AI 产物都在 {@code content/books/<code>/} 里。
 *
 * <p>三条约定：
 * <ul>
 *   <li>连接由 {@code spring.datasource.*} 提供，建表由 {@code spring.sql.init} 的 schema.sql 完成，
 *       这个类只负责 SQL 语义，不碰连接池与 DDL；</li>
 *   <li>{@code update()} 是「读整份 → 内存里改 → 只写变了的行」，一个事务包住，
 *       既不会把别人刚点的判定冲掉，也让 {@code updated_at} 说人话；</li>
 *   <li>校验失败（库挂了 / 连不上）时读返回空记忆 + {@code available()=false}，写直接抛 {@link IOException}，
 *       绝不假装写成功。</li>
 * </ul>
 */
public class MybatisMemoryStore implements MemoryRepository {

    private static final Logger log = LoggerFactory.getLogger(MybatisMemoryStore.class);

    private static final int RETRY_BACKOFF_MILLIS = 10_000;

    private final String bookCode;
    private final SqlSessionTemplate sqlSession;
    private final TransactionTemplate tx;
    private final boolean autoImport;
    private final Supplier<WorkbenchMemory> fileLoader;
    private final String storeLabel;

    private volatile boolean ready;
    private volatile String error;
    private volatile long nextAttemptAt;
    private volatile String importedNote = "";

    public MybatisMemoryStore(String bookCode,
                              SqlSessionTemplate sqlSession,
                              TransactionTemplate tx,
                              boolean autoImport,
                              Supplier<WorkbenchMemory> fileLoader,
                              String storeLabel) {
        this.bookCode = Objects.requireNonNull(bookCode, "bookCode");
        this.sqlSession = Objects.requireNonNull(sqlSession, "sqlSession");
        this.tx = Objects.requireNonNull(tx, "transactionTemplate");
        this.autoImport = autoImport;
        this.fileLoader = Objects.requireNonNull(fileLoader, "fileLoader");
        this.storeLabel = storeLabel == null ? "" : storeLabel;
    }

    // ---------------------------------------------------------------- 生命周期

    private void ensureReady() {
        if (ready) {
            return;
        }
        synchronized (this) {
            if (ready) {
                return;
            }
            long now = System.currentTimeMillis();
            if (error != null && now < nextAttemptAt) {
                return;
            }
            try {
                // 用一次最便宜的查询验证「连得上 + 表在」，比在启动时预热连接池省事
                sqlSession.getMapper(MemoryPersonMapper.class).count(bookCode);
                this.error = null;
                this.ready = true;
                autoImportIfEmpty();
            } catch (RuntimeException e) {
                this.ready = false;
                this.error = rootMessage(e);
                this.nextAttemptAt = now + RETRY_BACKOFF_MILLIS;
                log.error("记忆库不可用（{} · 书 {}）: {}", storeLabel, bookCode, error);
            }
        }
    }

    /** 库里这本书还没有判定、而 memory.yml 有时，迁一次；之后以库为准。 */
    private void autoImportIfEmpty() {
        if (!autoImport || total() > 0) {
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
        log.info("书 {} 的记忆库为空，已从 memory.yml 迁入 {}", bookCode, importedNote);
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
            markBroken(e);
            return new WorkbenchMemory();
        }
    }

    private WorkbenchMemory read() {
        WorkbenchMemory memory = new WorkbenchMemory();

        for (PersonRow row : sqlSession.getMapper(MemoryPersonMapper.class).selectByBook(bookCode)) {
            try {
                memory.decidePerson(row.name(), row.decision(), row.aliasOf(), row.note());
            } catch (IllegalArgumentException e) {
                log.warn("库里有一条读不懂的人物判定，已跳过: {} / {}（{}）", row.name(), row.decision(), e.getMessage());
            }
        }
        for (RelationRow row : sqlSession.getMapper(MemoryRelationMapper.class).selectByBook(bookCode)) {
            try {
                memory.decideRelation(row.relationKey(), row.decision(), row.note());
            } catch (IllegalArgumentException e) {
                log.warn("库里有一条读不懂的关系判定，已跳过: {} / {}（{}）", row.relationKey(), row.decision(), e.getMessage());
            }
        }
        for (ChapterRow row : sqlSession.getMapper(MemoryChapterMapper.class).selectByBook(bookCode)) {
            memory.reviewChapter(row.chapterId(), row.reviewed(), row.note());
        }
        return memory;
    }

    // ---------------------------------------------------------------- 写

    @Override
    public WorkbenchMemory update(Consumer<WorkbenchMemory> mutation) throws IOException {
        ensureReady();
        requireReady();
        WorkbenchMemory before = load();
        WorkbenchMemory working = copyOf(before);
        mutation.accept(working);
        try {
            applyDiff(before, working);
            return working;
        } catch (DataAccessException e) {
            markBroken(e);
            throw new IOException("写记忆库失败: " + error, e);
        }
    }

    @Override
    public void save(WorkbenchMemory memory) throws IOException {
        ensureReady();
        requireReady();
        try {
            write(memory);
        } catch (DataAccessException e) {
            markBroken(e);
            throw new IOException("写记忆库失败: " + error, e);
        }
    }

    private int[] write(WorkbenchMemory memory) {
        int[] counts = {memory.getPeople().size(), memory.getRelations().size(), memory.getChapters().size()};
        tx.executeWithoutResult(status -> {
            sqlSession.getMapper(MemoryPersonMapper.class).deleteAll(bookCode);
            sqlSession.getMapper(MemoryRelationMapper.class).deleteAll(bookCode);
            sqlSession.getMapper(MemoryChapterMapper.class).deleteAll(bookCode);
            for (Map.Entry<String, WorkbenchMemory.PersonDecision> e : memory.getPeople().entrySet()) {
                upsertPerson(e.getKey(), e.getValue());
            }
            for (Map.Entry<String, WorkbenchMemory.RelationDecision> e : memory.getRelations().entrySet()) {
                upsertRelation(e.getKey(), e.getValue());
            }
            for (Map.Entry<String, WorkbenchMemory.ChapterReview> e : memory.getChapters().entrySet()) {
                upsertChapter(e.getKey(), e.getValue());
            }
            sqlSession.getMapper(MemoryMetaMapper.class).put(bookCode, "imported_at", String.valueOf(Instant.now()));
        });
        return counts;
    }

    private void applyDiff(WorkbenchMemory before, WorkbenchMemory after) {
        List<Runnable> ops = new ArrayList<>();

        for (Map.Entry<String, WorkbenchMemory.PersonDecision> e : after.getPeople().entrySet()) {
            if (!e.getValue().equals(before.getPeople().get(e.getKey()))) {
                ops.add(() -> upsertPerson(e.getKey(), e.getValue()));
            }
        }
        before.getPeople().keySet().stream()
                .filter(k -> !after.getPeople().containsKey(k))
                .forEach(k -> ops.add(() ->
                        sqlSession.getMapper(MemoryPersonMapper.class).delete(bookCode, k)));

        for (Map.Entry<String, WorkbenchMemory.RelationDecision> e : after.getRelations().entrySet()) {
            if (!e.getValue().equals(before.getRelations().get(e.getKey()))) {
                ops.add(() -> upsertRelation(e.getKey(), e.getValue()));
            }
        }
        before.getRelations().keySet().stream()
                .filter(k -> !after.getRelations().containsKey(k))
                .forEach(k -> ops.add(() ->
                        sqlSession.getMapper(MemoryRelationMapper.class).delete(bookCode, k)));

        for (Map.Entry<String, WorkbenchMemory.ChapterReview> e : after.getChapters().entrySet()) {
            if (!e.getValue().equals(before.getChapters().get(e.getKey()))) {
                ops.add(() -> upsertChapter(e.getKey(), e.getValue()));
            }
        }
        before.getChapters().keySet().stream()
                .filter(k -> !after.getChapters().containsKey(k))
                .forEach(k -> ops.add(() ->
                        sqlSession.getMapper(MemoryChapterMapper.class).delete(bookCode, k)));

        if (ops.isEmpty()) {
            return;
        }
        tx.executeWithoutResult(status -> ops.forEach(Runnable::run));
    }

    private void upsertPerson(String name, WorkbenchMemory.PersonDecision d) {
        sqlSession.getMapper(MemoryPersonMapper.class)
                .upsert(bookCode, name, d.decision(), nullSafe(d.aliasOf()), nullSafe(d.note()));
    }

    private void upsertRelation(String key, WorkbenchMemory.RelationDecision d) {
        sqlSession.getMapper(MemoryRelationMapper.class)
                .upsert(bookCode, key, d.decision(), nullSafe(d.note()));
    }

    private void upsertChapter(String id, WorkbenchMemory.ChapterReview c) {
        sqlSession.getMapper(MemoryChapterMapper.class)
                .upsert(bookCode, id, c.reviewed(), nullSafe(c.note()));
    }

    private void requireReady() throws IOException {
        if (!ready) {
            throw new IOException("记忆库不可用: " + (error == null ? "未知原因" : error));
        }
    }

    private void markBroken(DataAccessException e) {
        this.ready = false;
        this.error = rootMessage(e);
        this.nextAttemptAt = System.currentTimeMillis() + RETRY_BACKOFF_MILLIS;
        log.error("记忆库访问失败（书 {}）: {}", bookCode, error);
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
            java.sql.Timestamp ts = sqlSession.getMapper(MemoryMetaMapper.class).lastModified(bookCode);
            return ts == null ? null : ts.toInstant();
        } catch (DataAccessException e) {
            return null;
        }
    }

    @Override
    public String describe() {
        return storeLabel.isBlank()
                ? "数据库 · 书 " + bookCode
                : storeLabel + " · 书 " + bookCode;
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

    /** 库里这本书的判定数量。 */
    public Counts counts() {
        ensureReady();
        if (!ready) {
            return new Counts(0, 0, 0);
        }
        try {
            return new Counts(
                    sqlSession.getMapper(MemoryPersonMapper.class).count(bookCode),
                    sqlSession.getMapper(MemoryRelationMapper.class).count(bookCode),
                    sqlSession.getMapper(MemoryChapterMapper.class).count(bookCode));
        } catch (DataAccessException e) {
            return new Counts(0, 0, 0);
        }
    }

    public String importedNote() {
        return importedNote;
    }

    public String meta(String key) {
        ensureReady();
        if (!ready) {
            return null;
        }
        return sqlSession.getMapper(MemoryMetaMapper.class).get(bookCode, key);
    }

    public record Counts(int people, int relations, int chapters) {

        public int total() {
            return people + relations + chapters;
        }
    }

    private int total() {
        return sqlSession.getMapper(MemoryPersonMapper.class).count(bookCode)
                + sqlSession.getMapper(MemoryRelationMapper.class).count(bookCode)
                + sqlSession.getMapper(MemoryChapterMapper.class).count(bookCode);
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

    private static String rootMessage(Throwable e) {
        Throwable cur = e;
        while (cur.getCause() != null && cur.getCause() != cur) {
            cur = cur.getCause();
        }
        String msg = cur.getMessage() == null ? cur.getClass().getSimpleName() : cur.getMessage();
        return msg.replaceAll("\\s+", " ").strip();
    }
}

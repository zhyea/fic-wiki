package org.chobit.ficwiki.command;

import org.chobit.ficwiki.cli.WikiExitCode;
import org.chobit.ficwiki.config.WikiProperties;
import org.chobit.ficwiki.workbench.FileMemoryStore;
import org.chobit.ficwiki.workbench.JdbcMemoryStore;
import org.chobit.ficwiki.workbench.WorkbenchMemory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * memory：记忆库的查看与搬运。判定入库之后，{@code content/_review/memory.yml}
 * 从一个"权威文件"变成了"迁移来源 + 导出快照"，这个命令就是两边之间的那道门。
 *
 * <pre>
 * --op=status   默认。看判定存在哪、有多少条、库和文件是否一致
 * --op=import   memory.yml → 数据库（库非空时拒绝，加 --force 覆盖）
 * --op=export   数据库 → memory.yml（先备份旧文件；库为空时拒绝，加 --force 写空）
 * </pre>
 *
 * <p>为什么两个方向都要 {@code --force}：这两个动作都<b>覆盖</b>一侧的权威数据，
 * 而"库里应该是空的"和"文件应该是空的"这两种情况，八成是连错了库或走错了目录。
 */
@Component
public class MemoryCommand {

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter FILE_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private static final String SNAPSHOT_HEADER = """
            # 工作台记忆快照（由 `memory --op=export` 从数据库导出，别手改）。
            # 它的用处：迁库留档、给 CI / 离线环境做 wiki.memory.mode=file 的输入。
            # 要让改动进库，请跑 `memory --op=import --force`。
            # people:    keep 保留 / drop 忽略 / alias 归并到 alias-of
            # relations: confirm 确认 / reject 否决，键为 from|to|kind
            # chapters:  reviewed 标记这章已人工过目
            """;

    private final WikiProperties props;
    private final FileMemoryStore fileStore;
    private final JdbcMemoryStore dbStore;

    public MemoryCommand(WikiProperties props, FileMemoryStore fileStore, JdbcMemoryStore dbStore) {
        this.props = props;
        this.fileStore = fileStore;
        this.dbStore = dbStore;
    }

    public int run(ApplicationArguments args) {
        String op = stringOption(args, "op", "status");
        return switch (op) {
            case "status" -> status();
            case "import" -> importFromFile(args.containsOption("force"));
            case "export" -> exportToFile(args.containsOption("force"));
            default -> {
                System.out.println("[ERROR] 未知 --op=" + op + "，支持: status / import / export");
                yield WikiExitCode.USAGE_ERROR;
            }
        };
    }

    // ---------------------------------------------------------------- status

    private int status() {
        boolean dbMode = props.memory() != null && props.memory().isDb();
        System.out.printf("模式: %s%n", dbMode ? "db（判定入库，content/_review/memory.yml 为导出快照）"
                : "file（只读写 content/_review/memory.yml）");
        System.out.printf("权威存储: %s%n", dbMode ? dbStore.describe() : fileStore.describe());
        if (dbMode && !dbStore.available()) {
            System.out.printf("可用: 否 —— %s%n", dbStore.healthMessage());
            System.out.println("      库连不上时工作台只显示空判定、merge 会拒绝执行；先把库起起来。");
        }

        if (dbMode && dbStore.available()) {
            JdbcMemoryStore.Counts c = dbStore.counts();
            System.out.printf("库内判定: 人 %d / 关系 %d / 章 %d  共 %d 条  最近更新 %s%n",
                    c.people(), c.relations(), c.chapters(), c.total(), stamp(dbStore.lastModified()));
            String imported = dbStore.importedNote();
            String importedAt = dbStore.meta("imported_at");
            if (!imported.isEmpty()) {
                System.out.printf("首次迁移: 本次启动已自动迁入 %s（imported_at=%s）%n", imported, importedAt);
            }
        }

        WorkbenchMemory file = fileStore.load();
        System.out.printf("文件快照: %s %s  人 %d / 关系 %d / 章 %d  修改时间 %s%n",
                fileStore.describe(), fileStore.exists() ? "存在" : "不存在",
                file.getPeople().size(), file.getRelations().size(), file.getChapters().size(),
                stamp(fileStore.lastModified()));

        if (dbMode && dbStore.available()) {
            JdbcMemoryStore.Counts c = dbStore.counts();
            int fileTotal = file.getPeople().size() + file.getRelations().size() + file.getChapters().size();
            if (c.total() == fileTotal) {
                System.out.println("一致性: 条数相同（内容差异需看具体条目，这里只做量级对账）");
            } else {
                System.out.printf("一致性: 不一致 —— 库 %d 条 vs 文件 %d 条。导库后记得跑 --op=export 刷新快照%n",
                        c.total(), fileTotal);
            }
        }
        return WikiExitCode.OK;
    }

    // ---------------------------------------------------------------- import

    private int importFromFile(boolean force) {
        if (props.memory() == null || !props.memory().isDb()) {
            System.out.println("[ERROR] 当前是 file 模式（wiki.memory.mode=file），判定本来就以文件为准，无需导入");
            System.out.println("        要入库请把 wiki.memory.mode 设为 db 后重跑");
            return WikiExitCode.USAGE_ERROR;
        }
        if (!dbStore.available()) {
            System.out.printf("[ERROR] 记忆库不可用: %s%n", dbStore.healthMessage());
            return WikiExitCode.VALIDATION_FAILED;
        }
        if (!fileStore.exists()) {
            System.out.printf("[ERROR] 没有可导入的文件: %s%n", fileStore.describe());
            return WikiExitCode.VALIDATION_FAILED;
        }

        WorkbenchMemory file = fileStore.load();
        int fileTotal = file.getPeople().size() + file.getRelations().size() + file.getChapters().size();
        JdbcMemoryStore.Counts before = dbStore.counts();
        if (fileTotal == 0) {
            System.out.printf("[ERROR] 文件里没有任何判定，拒绝把库清空: %s%n", fileStore.describe());
            System.out.println("        真要清空，直接在库里 truncate 三张表");
            return WikiExitCode.VALIDATION_FAILED;
        }
        if (before.total() > 0 && !force) {
            System.out.printf("[ERROR] 库里已有 %d 条判定，导入是整份覆盖，需显式 --force%n", before.total());
            System.out.printf("        当前: 人 %d / 关系 %d / 章 %d；文件: 人 %d / 关系 %d / 章 %d%n",
                    before.people(), before.relations(), before.chapters(),
                    file.getPeople().size(), file.getRelations().size(), file.getChapters().size());
            System.out.println("        导入前建议先 --op=export 留一份库内快照");
            return WikiExitCode.USAGE_ERROR;
        }

        try {
            dbStore.save(file);
        } catch (IOException e) {
            System.out.println("[ERROR] 导入失败: " + e.getMessage());
            return WikiExitCode.VALIDATION_FAILED;
        }
        System.out.printf("导入完成: %s → %s%n", fileStore.describe(), dbStore.describe());
        System.out.printf("        人 %d / 关系 %d / 章 %d（覆盖前库里 %d 条）%n",
                file.getPeople().size(), file.getRelations().size(), file.getChapters().size(), before.total());
        return WikiExitCode.OK;
    }

    // ---------------------------------------------------------------- export

    private int exportToFile(boolean force) {
        if (!dbStore.available()) {
            System.out.printf("[ERROR] 记忆库不可用: %s%n", dbStore.healthMessage());
            return WikiExitCode.VALIDATION_FAILED;
        }
        JdbcMemoryStore.Counts counts = dbStore.counts();
        if (counts.total() == 0 && !force) {
            System.out.println("[ERROR] 库里没有任何判定，拒绝写出一份空快照（会把现有文件覆盖掉）");
            System.out.println("        确认库真是空的、就是要清空文件，再加 --force");
            return WikiExitCode.VALIDATION_FAILED;
        }

        WorkbenchMemory memory = dbStore.load();
        try {
            backupExisting();
            fileStore.save(memory, SNAPSHOT_HEADER);
        } catch (IOException e) {
            System.out.println("[ERROR] 导出失败: " + e.getMessage());
            return WikiExitCode.VALIDATION_FAILED;
        }
        System.out.printf("导出完成: %s → %s%n", dbStore.describe(), fileStore.describe());
        System.out.printf("        人 %d / 关系 %d / 章 %d%n",
                memory.getPeople().size(), memory.getRelations().size(), memory.getChapters().size());
        return WikiExitCode.OK;
    }

    /** 导出的第一件事是保住旧文件：导出会整份覆盖它。 */
    private void backupExisting() throws IOException {
        if (!fileStore.exists()) {
            return;
        }
        Path dir = props.contentPath().resolve("_review").resolve("memory-backup");
        Files.createDirectories(dir);
        Path target = dir.resolve("memory-" + LocalDateTime.now().format(FILE_STAMP) + ".yml");
        Files.copy(fileStore.file(), target, StandardCopyOption.REPLACE_EXISTING);
        System.out.printf("旧快照已备份: %s%n", FileMemoryStore.relative(target));
    }

    // ---------------------------------------------------------------- 工具

    private static String stringOption(ApplicationArguments args, String name, String fallback) {
        if (!args.containsOption(name)) {
            return fallback;
        }
        var values = args.getOptionValues(name);
        if (values == null || values.isEmpty()) {
            return fallback;
        }
        String v = values.get(0);
        return v == null || v.isBlank() ? fallback : v.strip().toLowerCase(Locale.ROOT);
    }

    private static String stamp(Instant instant) {
        if (instant == null) {
            return "—";
        }
        return LocalDateTime.ofInstant(instant, ZoneId.systemDefault()).format(STAMP);
    }
}

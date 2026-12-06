package org.chobit.ficwiki.command;

import org.chobit.ficwiki.book.BookEnv;
import org.chobit.ficwiki.book.BookException;
import org.chobit.ficwiki.book.BookResolver;
import org.chobit.ficwiki.cli.WikiExitCode;
import org.chobit.ficwiki.model.Entity;
import org.chobit.ficwiki.wiki.EntityStore;
import org.chobit.ficwiki.wiki.EntityWriter;
import org.springframework.boot.ApplicationArguments;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/**
 * entity-export：把词条库写回 {@code wiki/**&#47;*.md}，作为可进 git 的留档快照。
 *
 * <pre>
 * --dry-run   只报告将写多少条，不落盘
 * </pre>
 *
 * <p>存在的理由只有「备份」：词条的真身在库里，md 是导出物。别把它当编辑入口 ——
 * 改 md 不会回流到库，下次导出就被覆盖。要改内容走 studio。
 */
@Component
public class EntityExportCommand {

    private final BookResolver resolver;
    private final EntityStore store;
    private final EntityWriter writer;

    public EntityExportCommand(BookResolver resolver, EntityStore store, EntityWriter writer) {
        this.resolver = resolver;
        this.store = store;
        this.writer = writer;
    }

    public int run(ApplicationArguments args) {
        BookEnv book;
        try {
            book = resolver.forArgs(args);
        } catch (BookException e) {
            System.out.println("[ERROR] " + e.getMessage());
            return WikiExitCode.USAGE_ERROR;
        }
        if (!store.enabled()) {
            System.out.println("[ERROR] 当前是 file 模式（wiki.memory.mode=file），词条本来就在 md 里，无需导出");
            return WikiExitCode.USAGE_ERROR;
        }

        List<Entity> entities;
        try {
            entities = store.loadAll(book.code());
        } catch (RuntimeException e) {
            System.out.println("[ERROR] 读词条库失败: " + e.getMessage());
            return WikiExitCode.VALIDATION_FAILED;
        }
        if (entities.isEmpty()) {
            System.out.println("[ERROR] 词条库里没有这本书的词条，先跑 entity-import");
            return WikiExitCode.USAGE_ERROR;
        }

        boolean dryRun = args.containsOption("dry-run");
        System.out.printf("书籍: %s（%s）%n", book.title(), book.code());
        System.out.printf("导出 %d 条到 %s%s%n", entities.size(), book.paths().wiki(),
                dryRun ? "  [DRY-RUN]" : "");

        int written = 0;
        int failed = 0;
        for (Entity e : entities) {
            if (dryRun) {
                written++;
                continue;
            }
            try {
                Path file = writer.write(book.paths(), e);
                written++;
                System.out.printf("  %-32s → %s%n", e.id(), book.paths().content().relativize(file));
            } catch (IOException ex) {
                failed++;
                System.out.printf("  %-32s 写入失败: %s%n", e.id(), ex.getMessage());
            }
        }
        System.out.printf("完成: 写入 %d 条，失败 %d 条%n", written, failed);
        return failed > 0 ? WikiExitCode.RENDER_FAILED : WikiExitCode.OK;
    }
}

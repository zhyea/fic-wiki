package org.chobit.ficwiki.command;

import org.chobit.ficwiki.book.BookEnv;
import org.chobit.ficwiki.book.BookException;
import org.chobit.ficwiki.book.BookResolver;
import org.chobit.ficwiki.cli.WikiExitCode;
import org.chobit.ficwiki.model.Entity;
import org.chobit.ficwiki.wiki.EntityImporter;
import org.chobit.ficwiki.wiki.EntityMarkdown;
import org.chobit.ficwiki.wiki.EntityStore;
import org.springframework.boot.ApplicationArguments;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * entity-import：把 {@code wiki/**&#47;*.md} 搬进词条库，之后运行期不再读 md。
 *
 * <pre>
 * --force      连人工写过的词条也按 md 覆盖（默认跳过，source='edit' 的保留）
 * --dry-run    只报告会写多少条，不动库
 * </pre>
 *
 * <p>可反复执行：按 (book_code, entity_id) upsert，不会产生重复行，也不会清掉库里 db 独有
 * （merge 直接产出、没有 md）的词条 —— 导入是「补齐」不是「同步镜像」。
 */
@Component
public class EntityImportCommand {

    private final EntityImporter importer;
    private final BookResolver resolver;
    private final EntityStore store;

    public EntityImportCommand(EntityImporter importer, BookResolver resolver, EntityStore store) {
        this.importer = importer;
        this.resolver = resolver;
        this.store = store;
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
            System.out.println("[ERROR] 当前是 file 模式（wiki.memory.mode=file），没有词条库可导入");
            return WikiExitCode.USAGE_ERROR;
        }

        boolean force = args.containsOption("force");
        boolean dryRun = args.containsOption("dry-run");

        System.out.printf("书籍: %s（%s）%n", book.title(), book.code());
        System.out.printf("来源: %s%n", book.paths().wiki());
        System.out.printf("覆盖率: %s%s%n", force ? "连人工版本一起按 md 覆盖" : "跳过人工写过的词条",
                dryRun ? "  [DRY-RUN]" : "");

        if (dryRun) {
            EntityMarkdown.Scan scan = EntityMarkdown.scan(book.paths().wiki(), book.paths().content());
            Map<String, String> sources = store.sourceOf(book.code());
            long edited = scan.entities().stream()
                    .filter(e -> EntityStore.SOURCE_EDIT.equals(sources.get(e.id())))
                    .count();
            System.out.printf("将入库 %d 条，其中人工写过会被跳过 %d 条；解析失败 %d 个%n",
                    scan.entities().size() - (force ? 0 : edited), force ? 0 : edited,
                    scan.errors().size());
            for (String err : scan.errors()) {
                System.out.println("  " + err);
            }
            return WikiExitCode.OK;
        }

        EntityImporter.Result result;
        try {
            result = importer.run(book.paths(), force);
        } catch (IOException e) {
            System.out.println("[ERROR] 导入失败: " + e.getMessage());
            return WikiExitCode.VALIDATION_FAILED;
        }

        System.out.printf("入库 %d 条，跳过（人工版本）%d 条，失败 %d 条%n",
                result.imported(), result.skipped(), result.errors().size());
        for (String err : result.errors()) {
            System.out.println("  " + err);
        }
        System.out.printf("库内总词条数: %d%n", store.count(book.code()));
        List<Entity> sample = store.loadAll(book.code());
        System.out.printf("回读校验: %d 条可读%n", sample.size());

        return result.errors().isEmpty() ? WikiExitCode.OK : WikiExitCode.VALIDATION_FAILED;
    }
}

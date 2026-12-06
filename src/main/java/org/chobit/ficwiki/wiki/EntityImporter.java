package org.chobit.ficwiki.wiki;

import org.chobit.ficwiki.book.BookPaths;
import org.chobit.ficwiki.model.Entity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * wiki/*.md → 词条库 的搬运。
 *
 * <p>只在两个地方被调用：{@code entity-import} 命令、以及关系图页「还没入库」横幅上的按钮。
 * 词条一旦入库，运行期就不再读 md，改 md 也不会影响页面 —— 这条边界靠「只有一个入口」维持。
 *
 * <p><b>默认不覆盖人写过的词条</b>（{@code source='edit'}）：md 是机器产物，重跑一次 merge 可能
 * 把旧版写回去，人改的内容不该被这种回放冲掉。确实要以 md 为准时用 {@code --force}。
 */
@Component
public class EntityImporter {

    private static final Logger log = LoggerFactory.getLogger(EntityImporter.class);

    /** imported / skipped（人写过而跳过）/ errors（解析失败的文件，不影响其余词条）。 */
    public record Result(int total, int imported, int skipped, List<String> errors) {
        public Result {
            errors = List.copyOf(errors);
        }
    }

    private final EntityStore store;

    public EntityImporter(EntityStore store) {
        this.store = store;
    }

    public Result run(BookPaths paths, boolean overwriteEdited) throws IOException {
        if (!store.enabled()) {
            throw new IOException("当前是 file 模式（wiki.memory.mode=file），没有词条库可导入");
        }
        EntityMarkdown.Scan scan = EntityMarkdown.scan(paths.wiki(), paths.content());
        Map<String, String> sources = store.sourceOf(paths.code());

        int imported = 0;
        int skipped = 0;
        List<String> errors = new ArrayList<>(scan.errors());
        for (Entity e : scan.entities()) {
            if (!overwriteEdited && EntityStore.SOURCE_EDIT.equals(sources.get(e.id()))) {
                skipped++;
                continue;
            }
            try {
                store.save(paths.code(), e, EntityStore.SOURCE_IMPORT);
                imported++;
            } catch (IOException ex) {
                errors.add(e.id() + " — " + ex.getMessage());
                log.warn("词条入库失败 {}: {}", e.id(), ex.getMessage());
            }
        }
        return new Result(scan.entities().size() + scan.errors().size(), imported, skipped, errors);
    }
}

package org.chobit.ficwiki.wiki;

import org.chobit.ficwiki.book.BookPaths;
import org.chobit.ficwiki.model.Entity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 词条集合的唯一入口：**库优先**。
 *
 * <p>正常路径：{@code wiki.memory.mode=db} → 读 {@code fw_entity}，不碰 {@code wiki/**&#47;*.md}。
 * md 只是导入源（{@code entity-import}）与留档快照，改它不会影响页面。
 *
 * <p>两条回退，都是为了让页面别变成白板，且都能在页面上看到原因：
 * <ul>
 *   <li>库里这本书一条词条都没有 → 读 md，提示「还没入库，跑 entity-import」；</li>
 *   <li>库连不上 → 读 md，并把连接错误写进 errors。</li>
 * </ul>
 *
 * <p>允许 {@code store == null}：单测只验文件解析，不需要数据库。
 */
@Component
public class EntityCatalogLoader {

    private static final Logger log = LoggerFactory.getLogger(EntityCatalogLoader.class);

    private final EntityStore store;

    public EntityCatalogLoader(EntityStore store) {
        this.store = store;
    }

    public EntityCatalog load(BookPaths paths) {
        List<String> errors = new ArrayList<>();

        if (store != null && store.enabled()) {
            try {
                List<Entity> fromDb = store.loadAll(paths.code());
                if (!fromDb.isEmpty()) {
                    return catalog(fromDb, errors);
                }
                if (!Files.isDirectory(paths.wiki())) {
                    return catalog(fromDb, errors);
                }
                log.info("词条库为空（{}），暂读 wiki/*.md；跑一次 entity-import 完成入库", paths.code());
                errors.add("词条库里还没有这本书的词条，当前显示的是 wiki/*.md —— "
                        + "跑一次 --spring.profiles.active=entity-import 完成入库");
            } catch (DataAccessException e) {
                String reason = e.getMostSpecificCause().getMessage();
                log.warn("词条库读取失败，暂读 wiki/*.md: {}", reason);
                errors.add("词条库不可用，当前显示的是 wiki/*.md —— " + reason);
            }
        }

        EntityMarkdown.Scan scan = EntityMarkdown.scan(paths.wiki(), paths.content());
        errors.addAll(scan.errors());
        return catalog(scan.entities(), errors);
    }

    private static EntityCatalog catalog(List<Entity> entities, List<String> errors) {
        List<Entity> sorted = new ArrayList<>(entities);
        sorted.sort(Comparator.comparing(e -> e.title() == null ? "" : e.title()));
        Map<String, Entity> byId = new LinkedHashMap<>();
        for (Entity e : sorted) {
            byId.put(e.id(), e);
        }
        return new EntityCatalog(sorted, List.copyOf(errors), byId);
    }
}

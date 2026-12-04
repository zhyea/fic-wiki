package org.chobit.ficwiki.wiki;

import org.chobit.ficwiki.model.Entity;

import java.util.List;
import java.util.Map;

/**
 * 词条集合 + 按 id 索引 + 解析错误清单。
 */
public record EntityCatalog(List<Entity> entities, List<String> errors, Map<String, Entity> byId) {

    public boolean empty() {
        return entities.isEmpty();
    }

    /** 出入度总和，用于全局图节点大小与列表排序。 */
    public int degree(String id) {
        int n = 0;
        Entity self = byId.get(id);
        if (self != null) {
            n += self.relations().size();
        }
        for (Entity e : entities) {
            if (e.id().equals(id)) {
                continue;
            }
            for (var r : e.relations()) {
                if (id.equals(r.target())) {
                    n++;
                }
            }
        }
        return n;
    }
}

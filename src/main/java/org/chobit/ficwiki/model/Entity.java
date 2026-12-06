package org.chobit.ficwiki.model;

import java.util.List;
import java.util.Map;

/**
 * 词条。对应 content/books/<code>/wiki/{type}/{id}.md。
 */
public record Entity(
        String id,
        EntityType type,
        String title,
        List<String> aliases,
        List<String> tags,
        EntityStatus status,
        int spoilerLevel,
        String firstAppear,
        String faction,
        String portrait,
        List<Relation> relations,
        Map<String, Object> properties,
        AiMeta ai,
        String body
) {

    public Entity {
        aliases = aliases == null ? List.of() : List.copyOf(aliases);
        tags = tags == null ? List.of() : List.copyOf(tags);
        relations = relations == null ? List.of() : List.copyOf(relations);
        properties = properties == null ? Map.of() : Map.copyOf(properties);
        status = status == null ? EntityStatus.DRAFT : status;
    }

    public boolean published() {
        return status == EntityStatus.PUBLISHED;
    }
}

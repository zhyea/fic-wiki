package org.chobit.ficwiki.wiki;

/**
 * fw_entity_relation 的读取行。seq 只用于排序，不带到 {@code Relation} 上 ——
 * 关系在内存里是有序 List，顺序就是 seq。
 */
public record EntityRelationRow(
        String entityId,
        int seq,
        String target,
        String kind,
        String note,
        String sourceRefs,
        String quote
) {
}

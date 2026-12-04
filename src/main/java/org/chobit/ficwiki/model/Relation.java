package org.chobit.ficwiki.model;

import java.util.List;

/**
 * 实体间关系。kind 必须命中 _types.yml 的 relationKinds 受控词表，
 * quote 必须是原文逐字片段，构建期做字面校验（防幻觉）。
 */
public record Relation(
        String target,
        String kind,
        String note,
        List<String> sourceRefs,
        String quote
) {

    public Relation {
        sourceRefs = sourceRefs == null ? List.of() : List.copyOf(sourceRefs);
    }
}

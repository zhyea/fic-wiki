package org.chobit.ficwiki.wiki;

/**
 * fw_entity 的读取行。只读路径用 record，写路径全走 {@code @Param} 标量。
 *
 * <p>JSON 列（aliases / tags / properties / ai）原样带出，由 {@link EntityStore} 负责解析 ——
 * MyBatis 不认识 record 的集合字段，硬映射只会得到 null。
 */
public record EntityRow(
        String entityId,
        String type,
        String title,
        String aliasesJson,
        String tagsJson,
        String status,
        int spoilerLevel,
        String firstAppear,
        String faction,
        String portrait,
        String propertiesJson,
        String aiJson,
        String body,
        String source
) {
}

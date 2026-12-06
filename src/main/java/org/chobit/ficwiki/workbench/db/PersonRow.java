package org.chobit.ficwiki.workbench.db;

/**
 * fw_memory_person 的读取行。只读路径用 record（写路径全走 {@code @Param} 标量，
 * 不让 MyBatis 去反射 record 的访问器）。
 */
public record PersonRow(String name, String decision, String aliasOf, String note) {
}

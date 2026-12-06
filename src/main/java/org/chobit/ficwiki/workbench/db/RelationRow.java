package org.chobit.ficwiki.workbench.db;

/** fw_memory_relation 的读取行：关系键为 {@code from|to|kind}，原样存，不做拆分。 */
public record RelationRow(String relationKey, String decision, String note) {
}

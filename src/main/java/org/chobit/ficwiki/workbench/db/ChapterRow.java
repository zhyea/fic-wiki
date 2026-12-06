package org.chobit.ficwiki.workbench.db;

/** fw_memory_chapter 的读取行。 */
public record ChapterRow(String chapterId, boolean reviewed, String note) {
}

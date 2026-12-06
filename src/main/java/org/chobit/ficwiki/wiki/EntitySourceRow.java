package org.chobit.ficwiki.wiki;

/**
 * fw_entity 的 (id, source) 投影。merge 只关心这两列，不必把整行正文拉回来。
 */
public record EntitySourceRow(String entityId, String source) {
}

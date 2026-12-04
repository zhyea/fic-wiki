package org.chobit.ficwiki.model;

import java.util.List;

/**
 * content/novel.yml —— 全书元信息。
 */
public record NovelMeta(
        String title,
        String author,
        String summary,
        List<Volume> volumes,
        Boolean publishChapters
) {

    public NovelMeta {
        volumes = volumes == null ? List.of() : List.copyOf(volumes);
    }

    public record Volume(int index, String title) {
    }
}

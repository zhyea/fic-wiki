package org.chobit.ficwiki.model;

import java.util.List;

/**
 * 章节。对应 content/books/<code>/chapters/{id}.md。
 * 《妖刀记》的章节单位是「折」：label 保留原始折号（如「第百二十折」），
 * title 为折名。原文折号存在跳号，故 order 一律用出现顺序，不可用折号推导。
 */
public record Chapter(
        String id,
        String label,
        String title,
        Integer volume,
        int order,
        String pov,
        List<String> characters,
        List<String> locations,
        String summary,
        int words,
        String sourceHash,
        String body
) {

    public Chapter {
        characters = characters == null ? List.of() : List.copyOf(characters);
        locations = locations == null ? List.of() : List.copyOf(locations);
    }

    /** 供页面展示的完整标题，如「第百二十折 秋叶几回，疑愁片片」。 */
    public String displayTitle() {
        if (label == null || label.isBlank()) {
            return title == null ? "" : title;
        }
        if (title == null || title.isBlank()) {
            return label;
        }
        return label + " " + title;
    }
}

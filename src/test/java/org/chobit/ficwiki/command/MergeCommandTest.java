package org.chobit.ficwiki.command;

import org.chobit.ficwiki.wiki.EntryDraftBuilder.DraftRelation;
import org.chobit.ficwiki.wiki.EntryDraftBuilder.EntryDraft;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 词条文件渲染。front matter 是后续 check / build / 前端读的唯一入口，
 * 格式错了整条链路都读不到，所以按字节钉。
 */
class MergeCommandTest {

    private static EntryDraft draft(String title, List<String> aliases, List<DraftRelation> relations) {
        return new EntryDraft("char-cai-lan", title, aliases, "c0001",
                List.of("c0001", "c0004"), "采蓝抬手，袖口滑落。", relations,
                "gpt-oss:20b", "sha256:abc123", false);
    }

    @Test
    @DisplayName("front matter 字段齐全且顺序可读")
    void frontMatterShape() {
        String md = MergeCommand.render(draft("采蓝", List.of("蓝儿"),
                List.of(new DraftRelation("char-du-zhuang-lian", "主仆",
                        List.of("c0001", "c0004"), "杜妆怜收采蓝为婢"))));

        assertTrue(md.startsWith("---\nid: char-cai-lan\n"));
        assertTrue(md.contains("type: character\n"));
        assertTrue(md.contains("title: \"采蓝\"\n"));
        assertTrue(md.contains("aliases: [\"蓝儿\"]\n"));
        assertTrue(md.contains("status: draft\n"));
        assertTrue(md.contains("spoilerLevel: 0\n"));
        assertTrue(md.contains("firstAppear: c0001\n"));
        assertTrue(md.contains("  - target: char-du-zhuang-lian\n"));
        assertTrue(md.contains("    kind: \"主仆\"\n"));
        assertTrue(md.contains("    sourceRefs: [\"c0001\", \"c0004\"]\n"));
        assertTrue(md.contains("    quote: \"杜妆怜收采蓝为婢\"\n"));
        assertTrue(md.contains("  reviewed: false\n"));
    }

    @Test
    @DisplayName("正文只留可核对的出处，不做推断")
    void bodyHoldsEvidenceOnly() {
        String md = MergeCommand.render(draft("采蓝", List.of(), List.of()));

        assertTrue(md.contains("## 出处"));
        assertTrue(md.contains("> 采蓝抬手，袖口滑落。"));
        assertTrue(md.contains("首次出现于 [[c0001]]"));
        assertTrue(md.contains("[[c0001]]、[[c0004]]"));
        assertTrue(md.contains("_正文待撰写"));
        assertFalse(md.contains("relations:"), "没有关系时不该留空的 relations 键");
    }

    @Test
    @DisplayName("引号与反斜杠转义，YAML 不被撑破")
    void quotesAreEscaped() {
        String md = MergeCommand.render(draft("外号\"刀\"的\\人", List.of(), List.of()));

        assertTrue(md.contains("title: \"外号\\\"刀\\\"的\\\\人\""));
        assertEquals(md.indexOf("\n---\n"), md.lastIndexOf("\n---\n"),
                "front matter 分隔线只能出现一次，正文里的引号不该带出新的分隔线");
    }
}

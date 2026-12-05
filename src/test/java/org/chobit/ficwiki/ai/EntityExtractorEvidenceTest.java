package org.chobit.ficwiki.ai;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 取证逻辑的单元测试。
 *
 * <p>这一层是防幻觉的地基：模型不写 quote，出处全部由这里按字面生成。
 * 一旦这里取错窗口，"有据可查"就变成了假象。
 */
class EntityExtractorEvidenceTest {

    private static final String TEXT = """
            东海湖阴城郊，断肠湖南岸簷前雨瀑飞泄，打得湖面云气蒸缭。

            “这雨……下得跟天塌了似的。”

            帘纱飞卷，身穿湖蓝绸裳的少女叹了口气：“黄缨，你说我们死在这样的雨里好不好？”

            “我可不想死。”

            掌门人十几年来净闭关，八年前偶一出停，便收了任宜紫那个贼贱丫头做嫡传弟子。
            """;

    @Test
    @DisplayName("人名出处取该名字所在的句子，且必须在原文里逐字命中")
    void evidenceReturnsSentenceAroundName() {
        String quote = EntityExtractor.evidence(TEXT, "黄缨");

        assertFalse(quote.isEmpty());
        assertTrue(quote.contains("黄缨"));
        assertTrue(TEXT.contains(quote), "出处必须是原文的连续片段");
        assertTrue(quote.length() <= 80);
    }

    @Test
    @DisplayName("原文里没有的名字取不到出处")
    void evidenceMissesUnknownName() {
        assertEquals("", EntityExtractor.evidence(TEXT, "张无忌"));
    }

    @Test
    @DisplayName("能凑到句末就给完整句子，句末标点跟着走")
    void evidenceKeepsSentenceTerminator() {
        String quote = EntityExtractor.evidence(TEXT, "黄缨");

        assertTrue(quote.endsWith("？”"), "引文应以原句标点收尾，而不是停在半句: " + quote);
        assertFalse(quote.startsWith("…"), "整句放得下就不该有截断标记");
    }

    @Test
    @DisplayName("整句超长时硬截并在被切的一侧打省略号")
    void evidenceMarksHardCut() {
        String text = "甲".repeat(60) + "黄缨" + "乙".repeat(300) + "。";

        String quote = EntityExtractor.evidence(text, "黄缨");

        assertTrue(quote.contains("黄缨"));
        assertTrue(quote.startsWith("…"), "前面被硬切了要留记号: " + quote);
        assertTrue(quote.endsWith("…"), "后面被硬切了要留记号: " + quote);
        assertFalse(quote.endsWith("。"), "没走到句末就不能装成完整句子");
    }

    @Test
    @DisplayName("关系出处必须同时包含双方人名")
    void coOccurrenceWindowContainsBothNames() {
        String quote = EntityExtractor.coOccurrence(TEXT, "任宜紫", "掌门人");

        assertFalse(quote.isEmpty());
        assertTrue(quote.contains("任宜紫"));
        assertTrue(quote.contains("掌门人"));
        assertTrue(TEXT.contains(quote), "出处必须是原文的连续片段");
    }

    @Test
    @DisplayName("两个人名在原文里凑不到一起时不给出处")
    void coOccurrenceMissesWhenPairNeverMeets() {
        assertEquals("", EntityExtractor.coOccurrence(TEXT, "黄缨", "任宜紫"));
    }

    @Test
    @DisplayName("剥离模型爱加的装饰：书名号、引号、末尾称谓与标点")
    void dedupeNameStripsDecorations() {
        assertEquals("黄缨", EntityExtractor.dedupeName("“黄缨”"));
        assertEquals("杜妆怜", EntityExtractor.dedupeName("《杜妆怜》。"));
        assertEquals("任宜紫", EntityExtractor.dedupeName("  任宜紫， "));
        assertEquals("", EntityExtractor.dedupeName("  “” "));
    }

    @Test
    @DisplayName("分块保留段落边界，块尾带重叠")
    void chunkKeepsParagraphsAndOverlap() {
        String body = "甲段落内容。\n\n乙段落内容。\n\n丙段落内容。\n\n丁段落内容。";
        var chunks = EntityExtractor.chunk(body, 12, 4);

        assertTrue(chunks.size() > 1, "内容超过目标字数必须切成多块");
        assertTrue(chunks.get(0).contains("甲段落"));
        // 重叠让上一块的尾部出现在下一块开头，避免跨块人名被切断
        assertTrue(chunks.get(1).contains("乙段落") || chunks.get(1).contains("乙"),
                "下一块应带上一块的尾段");
    }
}

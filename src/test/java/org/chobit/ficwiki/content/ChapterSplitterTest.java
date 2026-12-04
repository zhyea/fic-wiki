package org.chobit.ficwiki.content;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChapterSplitterTest {

    private static final String SAMPLE = """
            《妖刀记（1-26卷）》全集
            作者：默默猴
            声明:本书由奇书网(www.Qisuu.com)自网络收集整理制作,仅供交流学习使用.

            第一折寄魂妖刀四大剑门
            东海湖阴城郊，断肠湖南岸雨瀑飞泄。

            黄缨叹了口气。

            第二卷红螺染枫
            第二折残兵之殇风雨断肠
            正文二。

            第三折万劫不复祸起青苎
            正文三。

            第二卷完
            """;

    @Test
    void splitsByZheAndTracksVolume() {
        ChapterSplitter.Result result = ChapterSplitter.split(SAMPLE);

        List<ChapterSplitter.RawChapter> chapters = result.chapters();
        assertThat(chapters).hasSize(3);

        assertThat(chapters.get(0).label()).isEqualTo("第一折");
        assertThat(chapters.get(0).title()).isEqualTo("寄魂妖刀四大剑门");
        assertThat(chapters.get(0).volume()).isEqualTo(1);

        assertThat(chapters.get(1).label()).isEqualTo("第二折");
        assertThat(chapters.get(1).volume()).isEqualTo(2);

        assertThat(chapters.get(2).label()).isEqualTo("第三折");
        assertThat(chapters.get(2).volume()).isEqualTo(2);
    }

    @Test
    void dropsAdsAndLeadingMatter() {
        ChapterSplitter.Result result = ChapterSplitter.split(SAMPLE);

        assertThat(result.droppedAdLines()).isEqualTo(1);
        assertThat(result.droppedLeadingLines()).isEqualTo(2);
    }

    @Test
    void stripsVolumeEndMarkers() {
        ChapterSplitter.Result result = ChapterSplitter.split(SAMPLE);
        boolean anyBodyContainsVolumeEnd = result.chapters().stream()
                .anyMatch(c -> c.body().contains("卷完"));
        assertThat(anyBodyContainsVolumeEnd).isFalse();
    }

    @Test
    void toleratesMixedBracketVolumeEnd() {
        // 实测存在 (第二十四卷完） 这种半角开 + 全角闭的写法
        String text = """
                第一折标题
                正文
                (第二十四卷完）
                第二折标题
                正文二
                """;
        ChapterSplitter.Result result = ChapterSplitter.split(text);
        assertThat(result.chapters()).hasSize(2);
        assertThat(result.chapters().get(0).body()).doesNotContain("卷完");
    }

    @Test
    void doesNotSplitOnLooseNumberWords() {
        // 「第」开头但不是折/卷的正文不应被误切
        String text = """
                第一折标题
                第一次见面时他说了句话。
                第九天的雨很大。
                """;
        ChapterSplitter.Result result = ChapterSplitter.split(text);
        assertThat(result.chapters()).hasSize(1);
        assertThat(result.chapters().get(0).body()).contains("第一次见面");
    }

    @Test
    void failsWhenNoChapterFound() {
        assertThatThrownBy(() -> ChapterSplitter.split("全是正文，没有任何折标题。"))
                .isInstanceOf(ContentException.class)
                .hasMessageContaining("未识别到任何章节");
    }

    @Test
    void compressesConsecutiveBlankLines() {
        String text = "第一折标题\n甲。\n\n\n\n乙。\n";
        ChapterSplitter.Result result = ChapterSplitter.split(text);
        assertThat(result.chapters().get(0).body()).isEqualTo("甲。\n\n乙。");
    }

    @Test
    void splitsOnNianFormTitles() {
        // 原文 121-129 折写作「第百廿一折」，用廿而非二十
        String text = """
                第百二十折甲
                正文一
                第百廿一折乙
                正文二
                第百廿九折丙
                正文三
                """;
        ChapterSplitter.Result result = ChapterSplitter.split(text);
        assertThat(result.chapters()).hasSize(3);
        assertThat(result.chapters().get(1).label()).isEqualTo("第百廿一折");
        assertThat(result.chapters().get(1).body()).isEqualTo("正文二");
    }

    @Test
    void skipsVolumeIntroBlock() {
        String text = """
                第一折甲
                正文一
                第二卷乙卷
                【内容简介】
                简介文字不应进正文
                <center><imgsrc=../txt/2.jpg></center>
                第二折丙
                正文二
                """;
        ChapterSplitter.Result result = ChapterSplitter.split(text);

        assertThat(result.chapters()).hasSize(2);
        assertThat(result.chapters().get(0).body()).doesNotContain("简介文字");
        assertThat(result.chapters().get(1).body()).isEqualTo("正文二");
        assertThat(result.droppedIntroLines()).isEqualTo(3);
    }

    @Test
    void volumeTitleWithoutFollowingZheDoesNotDropBody() {
        // 回归测试：卷标题后缺折标题时，后续正文必须保留，不得静默丢弃
        String text = """
                第一折甲
                正文一
                第九卷末卷
                这段正文没有折标题
                也跟着不该丢
                第二折乙
                正文二
                """;
        ChapterSplitter.Result result = ChapterSplitter.split(text);

        assertThat(result.chapters()).hasSize(2);
        assertThat(result.chapters().get(0).body()).contains("这段正文没有折标题");
        assertThat(result.chapters().get(0).body()).contains("也跟着不该丢");
        assertThat(result.droppedLeadingLines()).isZero();
    }
}

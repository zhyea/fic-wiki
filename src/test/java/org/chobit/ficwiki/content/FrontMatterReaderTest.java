package org.chobit.ficwiki.content;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FrontMatterReaderTest {

    @Test
    void parsesFrontMatterAndBody() {
        String raw = """
                ---
                id: c0001
                title: "第一章 雪落长街"
                ---
                正文第一行
                正文第二行
                """;

        FrontMatterReader.Parsed parsed = FrontMatterReader.parse("t.md", raw);

        Map<String, Object> fm = parsed.frontMatter();
        assertThat(fm.get("id")).isEqualTo("c0001");
        assertThat(fm.get("title")).isEqualTo("第一章 雪落长街");
        assertThat(parsed.body().strip()).isEqualTo("正文第一行\n正文第二行");
    }

    @Test
    void toleratesBom() {
        String raw = "\uFEFF---\nid: x\n---\n正文";
        FrontMatterReader.Parsed parsed = FrontMatterReader.parse("t.md", raw);
        assertThat(parsed.frontMatter().get("id")).isEqualTo("x");
    }

    @Test
    void acceptsEmptyFrontMatter() {
        FrontMatterReader.Parsed parsed = FrontMatterReader.parse("t.md", "---\n---\n正文");
        assertThat(parsed.frontMatter()).isEmpty();
        assertThat(parsed.body()).isEqualTo("正文");
    }

    @Test
    void failsWithoutFrontMatter() {
        assertThatThrownBy(() -> FrontMatterReader.parse("t.md", "直接是正文"))
                .isInstanceOf(ContentException.class)
                .hasMessageContaining("缺少 front matter");
    }

    @Test
    void failsOnUnclosedFrontMatter() {
        assertThatThrownBy(() -> FrontMatterReader.parse("t.md", "---\nid: x\n正文"))
                .isInstanceOf(ContentException.class)
                .hasMessageContaining("结束标记");
    }

    @Test
    void normalizesCrlf() {
        String raw = "---\r\nid: x\r\n---\r\n正文\r\n第二行";
        FrontMatterReader.Parsed parsed = FrontMatterReader.parse("t.md", raw);
        assertThat(parsed.body()).isEqualTo("正文\n第二行");
    }
}

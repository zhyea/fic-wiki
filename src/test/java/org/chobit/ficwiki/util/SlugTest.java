package org.chobit.ficwiki.util;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SlugTest {

    @Test
    void convertsChineseNameToPinyin() {
        assertThat(Slug.from("林某")).isEqualTo("lin-mou");
        assertThat(Slug.from("王二")).isEqualTo("wang-er");
        assertThat(Slug.from("杜妆怜")).isEqualTo("du-zhuang-lian");
    }

    @Test
    void handlesAsciiAndPunctuation() {
        assertThat(Slug.from("Rin Mou")).isEqualTo("rin-mou");
        assertThat(Slug.from("甲·乙")).isEqualTo("jia-yi");
    }

    @Test
    void handlesBlank() {
        assertThat(Slug.from("")).isEmpty();
        assertThat(Slug.from(null)).isEmpty();
    }

    @Test
    void prefixesAndDisambiguates() {
        assertThat(Slug.withPrefix("char", "林某", 1)).isEqualTo("char-lin-mou");
        assertThat(Slug.withPrefix("char", "林某", 2)).isEqualTo("char-lin-mou-2");
    }
}

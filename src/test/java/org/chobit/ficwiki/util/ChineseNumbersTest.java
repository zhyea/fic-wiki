package org.chobit.ficwiki.util;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ChineseNumbersTest {

    @Test
    void parsesSimpleDigits() {
        assertThat(ChineseNumbers.parse("一")).isEqualTo(1);
        assertThat(ChineseNumbers.parse("九")).isEqualTo(9);
        assertThat(ChineseNumbers.parse("12")).isEqualTo(12);
    }

    @Test
    void parsesTensAndHundreds() {
        assertThat(ChineseNumbers.parse("十")).isEqualTo(10);
        assertThat(ChineseNumbers.parse("二十")).isEqualTo(20);
        assertThat(ChineseNumbers.parse("二十六")).isEqualTo(26);
        assertThat(ChineseNumbers.parse("一百二十")).isEqualTo(120);
    }

    @Test
    void parsesOmittedLeadingOne() {
        // 《妖刀记》实际写法：第百二十折 = 120，百前省略「一」
        assertThat(ChineseNumbers.parse("百二十")).isEqualTo(120);
        assertThat(ChineseNumbers.parse("百三十")).isEqualTo(130);
        assertThat(ChineseNumbers.parse("百一十")).isEqualTo(110);
    }

    @Test
    void parsesNianAndSa() {
        // 第百廿一折 = 121（原文实际写法，用廿而非二十）
        assertThat(ChineseNumbers.parse("廿")).isEqualTo(20);
        assertThat(ChineseNumbers.parse("廿一")).isEqualTo(21);
        assertThat(ChineseNumbers.parse("百廿一")).isEqualTo(121);
        assertThat(ChineseNumbers.parse("百廿九")).isEqualTo(129);
        assertThat(ChineseNumbers.parse("卅")).isEqualTo(30);
    }

    @Test
    void rejectsGarbage() {
        assertThat(ChineseNumbers.parse("")).isEqualTo(-1);
        assertThat(ChineseNumbers.parse(null)).isEqualTo(-1);
        assertThat(ChineseNumbers.parse("第")).isEqualTo(-1);
    }
}

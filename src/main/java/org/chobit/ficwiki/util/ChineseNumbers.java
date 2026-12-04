package org.chobit.ficwiki.util;

/**
 * 中文数字解析。用于解析「第一折」「第百二十折」这类编号。
 * 注意《妖刀记》存在省略式写法：第百二十折 = 120（百前无「一」）。
 */
public final class ChineseNumbers {

    private ChineseNumbers() {
    }

    /**
     * @param raw 仅含中文数字（零〇一二三四五六七八九十百千）或阿拉伯数字
     * @return 数值；无法解析时返回 -1
     */
    public static int parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return -1;
        }
        String s = raw.trim();
        if (s.chars().allMatch(Character::isDigit)) {
            try {
                return Integer.parseInt(s);
            } catch (NumberFormatException e) {
                return -1;
            }
        }

        int section = 0;
        int number = 0;
        boolean any = false;

        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            // 廿/卅/卌 表示二十/三十/四十，是「数」而非「位」，直接累加到 section。
            // 例：第百廿一折 = 100 + 20 + 1 = 121
            if (c == '廿') {
                section += 20;
                number = 0;
                any = true;
                continue;
            }
            if (c == '卅') {
                section += 30;
                number = 0;
                any = true;
                continue;
            }
            if (c == '卌') {
                section += 40;
                number = 0;
                any = true;
                continue;
            }
            int digit = digitValue(c);
            if (digit >= 0) {
                number = digit;
                any = true;
                continue;
            }
            int unit = unitValue(c);
            if (unit > 0) {
                if (number == 0) {
                    number = 1;
                }
                section += number * unit;
                number = 0;
                any = true;
                continue;
            }
            return -1;
        }
        return any ? section + number : -1;
    }

    private static int digitValue(char c) {
        return switch (c) {
            case '零', '〇' -> 0;
            case '一' -> 1;
            case '二', '两' -> 2;
            case '三' -> 3;
            case '四' -> 4;
            case '五' -> 5;
            case '六' -> 6;
            case '七' -> 7;
            case '八' -> 8;
            case '九' -> 9;
            default -> Character.isDigit(c) ? c - '0' : -1;
        };
    }

    private static int unitValue(char c) {
        return switch (c) {
            case '十' -> 10;
            case '百' -> 100;
            case '千' -> 1000;
            default -> -1;
        };
    }
}

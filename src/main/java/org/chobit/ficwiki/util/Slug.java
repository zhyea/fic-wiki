package org.chobit.ficwiki.util;

import net.sourceforge.pinyin4j.PinyinHelper;
import net.sourceforge.pinyin4j.format.HanyuPinyinCaseType;
import net.sourceforge.pinyin4j.format.HanyuPinyinOutputFormat;
import net.sourceforge.pinyin4j.format.HanyuPinyinToneType;
import net.sourceforge.pinyin4j.format.HanyuPinyinVCharType;

import java.text.Normalizer;
import java.util.Locale;

/**
 * 中文标题 → ASCII kebab-case slug。
 * 词条 id 必须是 ASCII：规避 Windows 路径编码、git 乱码、各托管平台 URL 规范化差异。
 */
public final class Slug {

    private static final HanyuPinyinOutputFormat FORMAT = buildFormat();

    private Slug() {
    }

    public static String from(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (char c : text.toCharArray()) {
            String[] pinyin = toPinyin(c);
            if (pinyin != null && pinyin.length > 0) {
                sb.append(pinyin[0]).append('-');
            } else if (Character.isLetterOrDigit(c) && c < 128) {
                sb.append(Character.toLowerCase(c));
            } else {
                sb.append('-');
            }
        }
        return normalize(sb.toString());
    }

    public static String withPrefix(String typePrefix, String title, int disambiguator) {
        String base = from(title);
        if (base.isBlank()) {
            base = "entry";
        }
        String slug = typePrefix == null || typePrefix.isBlank() ? base : typePrefix + "-" + base;
        return disambiguator > 1 ? slug + "-" + disambiguator : slug;
    }

    private static String normalize(String raw) {
        String s = Normalizer.normalize(raw, Normalizer.Form.NFKD)
                .replaceAll("[^a-z0-9-]", "-")
                .replaceAll("-{2,}", "-")
                .replaceAll("^-|-$", "")
                .toLowerCase(Locale.ROOT);
        return s;
    }

    private static String[] toPinyin(char c) {
        if (c < 128) {
            return null;
        }
        try {
            return PinyinHelper.toHanyuPinyinStringArray(c, FORMAT);
        } catch (Exception e) {
            return null;
        }
    }

    private static HanyuPinyinOutputFormat buildFormat() {
        HanyuPinyinOutputFormat f = new HanyuPinyinOutputFormat();
        f.setCaseType(HanyuPinyinCaseType.LOWERCASE);
        f.setToneType(HanyuPinyinToneType.WITHOUT_TONE);
        f.setVCharType(HanyuPinyinVCharType.WITH_V);
        return f;
    }
}

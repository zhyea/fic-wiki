package org.chobit.ficwiki.content;

import org.chobit.ficwiki.util.ChineseNumbers;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 《妖刀记》txt 的切分器。
 *
 * 实测格式（见 docs/建设方案.md §7.0）：
 * <pre>
 * 第一折寄魂妖刀四大剑门        ← 折标题，折号与折名之间无分隔符
 * 第百廿一折重泉有罅，福祸自生   ← 折号用「廿」而非「二十」，必须支持
 * 第二卷红螺染枫                ← 卷标题，可能带前导空格
 * 第一卷完                      ← 卷结束标记，也可能写成 (第二十四卷完）
 * 【内容简介】 ...               ← 卷首简介块，需整体剔除
 * 声明:本书由奇书网(www.Qisuu.com)...  ← 广告行，需剔除
 * </pre>
 *
 * 两条安全原则：
 * <ol>
 *   <li>卷标题<b>不结束</b>当前章 —— 章节边界只由折标题界定。否则遇到「卷标题后缺折标题」
 *       的异常文本，会把整段正文静默丢弃。</li>
 *   <li>无法识别的内容一律归入当前章，宁可章节粒度变粗，也不丢正文。</li>
 * </ol>
 *
 * 原文折号存在跳号（若按跳号还原会错位），因此 order 一律按出现顺序。
 */
public final class ChapterSplitter {

    /** 折/卷号可用字符。廿=20、卅=30、卌=40 是原文实际使用的写法。 */
    private static final String NUM = "一二三四五六七八九十百零〇廿卅卌0-9";

    private static final Pattern JUAN_END = Pattern.compile(
            "^[（(]?\\s*第([" + NUM + "]+)卷\\s*完\\s*[）)]?$");
    private static final Pattern JUAN = Pattern.compile(
            "^第([" + NUM + "]+)卷\\s*(.*)$");
    private static final Pattern ZHE = Pattern.compile(
            "^第([" + NUM + "]+)折\\s*(.*)$");
    private static final Pattern AD = Pattern.compile(
            "(?i)(qisuu|奇书网|www\\.|https?://)");
    private static final String INTRO_MARK = "【内容简介】";

    private ChapterSplitter() {
    }

    public record RawChapter(String label, String title, int volume, String body) {

        /** 字数：剔除所有空白后的字符数。 */
        public int wordCount() {
            return body.replaceAll("\\s", "").length();
        }
    }

    public record Result(
            List<RawChapter> chapters,
            int droppedIntroLines,
            int droppedAdLines,
            int droppedLeadingLines
    ) {
    }

    public static Result split(String text) {
        String normalized = FrontMatterReader.normalize(text);
        String[] lines = normalized.split("\n", -1);

        List<RawChapter> chapters = new ArrayList<>();
        StringBuilder body = new StringBuilder();

        int volume = 1;
        int chapterVolume = 1;
        String label = null;
        String title = null;
        boolean started = false;
        boolean lastBlank = true;
        boolean skipIntro = false;
        int droppedIntro = 0;
        int droppedAds = 0;
        int droppedLeading = 0;

        for (String raw : lines) {
            String line = raw.strip();

            if (line.isEmpty()) {
                if (!lastBlank && body.length() > 0) {
                    body.append('\n');
                    lastBlank = true;
                }
                continue;
            }

            if (line.startsWith(INTRO_MARK)) {
                skipIntro = true;
                droppedIntro++;
                continue;
            }

            if (JUAN_END.matcher(line).matches()) {
                continue;
            }

            Matcher juan = JUAN.matcher(line);
            if (juan.matches()) {
                int v = ChineseNumbers.parse(juan.group(1));
                if (v > 0) {
                    volume = v;
                }
                // 不结束当前章：卷边界不代表章节边界
                continue;
            }

            Matcher zhe = ZHE.matcher(line);
            if (zhe.matches()) {
                if (started) {
                    chapters.add(new RawChapter(label, title, chapterVolume, trim(body)));
                }
                label = "第" + zhe.group(1) + "折";
                title = zhe.group(2).strip();
                chapterVolume = volume;
                body = new StringBuilder();
                lastBlank = true;
                started = true;
                skipIntro = false;
                continue;
            }

            if (skipIntro) {
                droppedIntro++;
                continue;
            }

            if (AD.matcher(line).find()) {
                droppedAds++;
                continue;
            }

            if (!started) {
                droppedLeading++;
                continue;
            }

            body.append(line).append('\n');
            lastBlank = false;
        }

        if (started) {
            chapters.add(new RawChapter(label, title, chapterVolume, trim(body)));
        }

        if (chapters.isEmpty()) {
            throw new ContentException("novel.txt", "未识别到任何章节标题，请检查折/章标题格式");
        }

        return new Result(List.copyOf(chapters), droppedIntro, droppedAds, droppedLeading);
    }

    private static String trim(StringBuilder sb) {
        return sb.toString().strip();
    }
}

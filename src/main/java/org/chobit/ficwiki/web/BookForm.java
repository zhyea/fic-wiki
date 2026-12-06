package org.chobit.ficwiki.web;

import org.chobit.ficwiki.book.BookEnv;
import org.chobit.ficwiki.book.BookMeta;

import java.util.ArrayList;
import java.util.List;

/**
 * 「书与生成」表单。
 *
 * <p>用可变 POJO 而不是 record：Spring MVC 的属性绑定对 record 走构造器绑定，
 * 校验失败时要回填用户刚敲的内容，拿一个可变对象最省事。
 *
 * <p>{@code build} 段三项用三态字符串（空 = 不写，落回全局默认；true/false = 显式写死）：
 * 布尔绑定表达不了「我没意见，用默认」，而这里的语义恰好是「没写就落回默认」。
 */
public class BookForm {

    private String title = "";
    private String author = "";
    private String summary = "";
    private String status = "draft";
    private String baseUrl = "";
    private String publishChapters = "";
    private String strict = "";
    private String minChapters = "";

    /** 从当前书回填表单。 */
    public static BookForm of(BookEnv book) {
        if (book == null) {
            return new BookForm();
        }
        BookForm f = new BookForm();
        BookMeta meta = book.meta();
        f.title = meta.title();
        f.author = meta.author();
        f.summary = meta.summary();
        f.status = meta.status();
        BookMeta.Build raw = meta.build();
        f.baseUrl = raw == null || raw.baseUrl() == null ? "" : raw.baseUrl();
        f.publishChapters = tri(raw == null ? null : raw.publishChapters());
        f.strict = tri(raw == null ? null : raw.strict());
        f.minChapters = raw == null || raw.minChapters() == null ? "" : String.valueOf(raw.minChapters());
        return f;
    }

    /**
     * 校验并转成 {@code BookMeta}；返回错误，空列表表示通过。
     *
     * <p>volumes 从现有 meta 原样带过来 —— 卷名是人工整理过的成果，改书名不该把它冲掉。
     */
    public BookMeta toMeta(BookEnv book, List<String> errors) {
        String t = trim(title);
        if (t.isEmpty()) {
            errors.add("书名不能为空");
        }
        String st = trim(status);
        if (!st.isEmpty() && !List.of("draft", "wip", "done", "archived").contains(st)) {
            errors.add("status 只能是 draft / wip / done / archived");
        }
        Integer min = null;
        String rawMin = trim(minChapters);
        if (!rawMin.isEmpty()) {
            try {
                min = Integer.parseInt(rawMin);
                if (min < 0) {
                    errors.add("min-chapters 不能为负");
                }
            } catch (NumberFormatException e) {
                errors.add("min-chapters 必须是整数");
            }
        }
        Boolean pub = parseTri(publishChapters, "publish-chapters", errors);
        Boolean str = parseTri(strict, "strict", errors);

        String base = normalizeBase(trim(baseUrl), errors);
        return new BookMeta(book.code(), t, trim(author), trim(summary),
                st.isEmpty() ? "draft" : st, book.meta().source(), book.meta().volumes(),
                new BookMeta.Build(base, pub, str, min));
    }

    /**
     * {@code /repo} → {@code /repo/}；空串回 {@code null}（= 用全局默认，相对路径模式）。
     *
     * <p>只收站内前缀：base-url 会原样拼进产物里的 href，带盘符、空格、反斜杠、{@code ..}
     * 的串写进去就是一堆点不开的链接。实测出现过「把 / 当成路径被 shell 替换成
     * C:/Program Files/... 然后一路写进 book.yml」的情况，所以这里必须拦，不能只补斜杠。
     */
    static String normalizeBase(String base, List<String> errors) {
        if (base.isEmpty()) {
            return null;
        }
        String b = base.startsWith("/") ? base : "/" + base;
        if (!b.endsWith("/")) {
            b = b + "/";
        }
        if (b.contains("\\") || b.contains(" ") || b.contains("..") || !b.matches("/[A-Za-z0-9._~\\-/]*")) {
            errors.add("base-url 只能是 / 或 /repo/ 这样的站内前缀（不能带盘符、空格、反斜杠或 ..）: " + base);
            return null;
        }
        return b;
    }

    private static Boolean parseTri(String value, String field, List<String> errors) {
        String v = trim(value);
        return switch (v) {
            case "" -> null;
            case "true" -> Boolean.TRUE;
            case "false" -> Boolean.FALSE;
            default -> {
                errors.add(field + " 取值不合法: " + v);
                yield null;
            }
        };
    }

    private static String tri(Boolean v) {
        return v == null ? "" : String.valueOf(v);
    }

    private static String trim(String v) {
        return v == null ? "" : v.strip();
    }

    public static List<String> newErrors() {
        return new ArrayList<>();
    }

    // ---------------------------------------------------------------- 绑定属性

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getAuthor() {
        return author;
    }

    public void setAuthor(String author) {
        this.author = author;
    }

    public String getSummary() {
        return summary;
    }

    public void setSummary(String summary) {
        this.summary = summary;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getPublishChapters() {
        return publishChapters;
    }

    public void setPublishChapters(String publishChapters) {
        this.publishChapters = publishChapters;
    }

    public String getStrict() {
        return strict;
    }

    public void setStrict(String strict) {
        this.strict = strict;
    }

    public String getMinChapters() {
        return minChapters;
    }

    public void setMinChapters(String minChapters) {
        this.minChapters = minChapters;
    }
}

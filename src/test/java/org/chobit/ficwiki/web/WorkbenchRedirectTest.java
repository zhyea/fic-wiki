package org.chobit.ficwiki.web;

import org.chobit.ficwiki.book.BookEnv;
import org.chobit.ficwiki.book.BookMeta;
import org.chobit.ficwiki.book.BookMetaLoader;
import org.chobit.ficwiki.book.BookPaths;
import org.chobit.ficwiki.book.BookRef;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 重定向 URL 的编码契约。
 *
 * <p>这里出过的两个事故都是静默的：{@code ?} 被编码成 {@code %3F} 导致筛选条件丢失；
 * 回跳串带中文时 Tomcat 干脆不发 Location 头，页面看着像"点按钮没反应"。
 * 所以这两条必须钉死。
 */
class WorkbenchRedirectTest {

    @Test
    @DisplayName("筛选条件要保留在回跳 URL 里，? 不能被转义成 %3F")
    void keepsQueryStringIntact() {
        String url = WorkbenchController.redirect("/workbench/people?filter=multi", "ok", "已记录");

        assertTrue(url.startsWith("redirect:/workbench/people?"));
        assertFalse(url.contains("%3F"), "问号被转义说明整条筛选条件已经废了");
        assertTrue(url.contains("filter=multi"));
    }

    @Test
    @DisplayName("回跳串带中文时整体编码成纯 ASCII，否则 Tomcat 不发 Location 头")
    void encodesNonAsciiToAscii() {
        String url = WorkbenchController.redirect("/workbench/people?filter=active&q=黄", "ok", "已记录");

        assertTrue(url.chars().allMatch(c -> c < 128), "Location 里不能出现非 ASCII 字符");
        assertTrue(url.contains("q=%E9%BB%84"), "中文筛选值要被百分号编码");
        assertTrue(url.contains("ok=%E5%B7%B2%E8%AE%B0%E5%BD%95"));
    }

    @Test
    @DisplayName("没有查询串时用 ? 起头")
    void addsQuestionMarkWhenNoQuery() {
        String url = WorkbenchController.redirect("/workbench/relations", "error", "写记忆失败");
        assertTrue(url.startsWith("redirect:/workbench/relations?error="));
    }

    @Test
    @DisplayName("没有查询串时路径也要完整保留，别退回工作台首页")
    void keepsPathWithoutQuery() {
        assertEquals("redirect:/workbench/people?ok=%E5%B7%B2%E8%AE%B0%E5%BD%95",
                WorkbenchController.redirect("/workbench/people", "ok", "已记录"));
        assertEquals("redirect:/workbench/people",
                WorkbenchController.redirect("/workbench/people", "ok", ""));
    }

    @Test
    @DisplayName("回跳地址越界时退回工作台首页，避免开放重定向")
    void rejectsForeignBackTarget() {
        assertEquals("redirect:/workbench",
                WorkbenchController.redirect("https://evil.example.com/x", "ok", ""));
        assertEquals("redirect:/workbench",
                WorkbenchController.redirect("", "ok", ""));
    }

    @Test
    @DisplayName("backUrl 按页面类型选对参数名")
    void buildsBackUrlPerPage() {
        assertEquals("/workbench/people?filter=active&q=%E9%BB%84",
                WorkbenchController.backUrl("/workbench/people", null, "active", null, "黄"));
        assertEquals("/workbench/chapters?volume=2&status=done",
                WorkbenchController.backUrl("/workbench/chapters", null, "2", "done", null));
        assertEquals("/workbench/relations?kind=%E5%90%8C%E9%97%A8&decision=active",
                WorkbenchController.backUrl("/workbench/relations", null, "同门", "active", null));
    }

    @Test
    @DisplayName("回跳串带上书，且书排在筛选条件之前")
    void backUrlCarriesBookFirst() {
        BookEnv book = book("yedaoji");
        assertEquals("/workbench/people?book=yedaoji&filter=active",
                WorkbenchController.backUrl("/workbench/people", book, "active", null, null));
        assertEquals("/workbench/chapters?book=yedaoji&volume=2&status=done&q=%E5%AF%84%E9%AD%82",
                WorkbenchController.backUrl("/workbench/chapters", book, "2", "done", "寄魂"));
    }

    /** 只用到 code，其余字段给最省的合法值。 */
    private static BookEnv book(String code) {
        BookPaths paths = new BookPaths(code, Path.of("content/books", code),
                Path.of("content/books", code, "chapters"), Path.of("content/books", code, "wiki"),
                Path.of("content/books", code, "_ai"), Path.of("content/books", code, "_review"),
                Path.of("dist", code));
        BookRef ref = new BookRef(code, "妖刀记", "默默猴", "draft", 130);
        BookMeta meta = new BookMeta(code, "妖刀记", "默默猴", "", "draft", "", List.of(), null);
        return new BookEnv(ref, meta, paths, new BookMetaLoader.Build("/", false, true, 2), null);
    }
}

package org.chobit.ficwiki.web;

import org.chobit.ficwiki.book.BookResolver;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * 切书：{@code GET /book?book=<code>&back=<path>} → 302 回原页面并带上 {@code ?book=}。
 *
 * <p>为什么不直接在页面上 {@code location.href} 拼参数：拼出来的是 {@code ?book=} 混在原有筛选串里，
 * 每处都要各写一遍转义与合并逻辑。收在一个端点里，规则只有一条 —— 书在最前，其余原样回跳。
 *
 * <p>redirect 之后由 {@link CurrentBook#remember} 落 Cookie，预览 iframe、静态资源这些不带参数的
 * 请求才还落在同一本书上。
 */
@Controller
public class BookSwitchController {

    @GetMapping("/book")
    public String switchBook(@RequestParam(name = BookResolver.PARAM, defaultValue = "") String code,
                             @RequestParam(name = "back", defaultValue = "/workbench") String back) {
        String target = safePath(back);
        if (code.isBlank()) {
            return "redirect:" + target;
        }
        return "redirect:" + target + (target.contains("?") ? "&" : "?")
                + BookResolver.PARAM + "=" + code.strip();
    }

    /** 只允许站内绝对路径 —— 回跳参数是用户可控的，别拿去拼外部地址。 */
    private static String safePath(String back) {
        if (back == null || !back.startsWith("/") || back.startsWith("//") || back.contains("\\")) {
            return "/workbench";
        }
        return back;
    }
}

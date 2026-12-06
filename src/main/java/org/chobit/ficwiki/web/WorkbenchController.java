package org.chobit.ficwiki.web;

import jakarta.servlet.http.HttpServletRequest;
import org.chobit.ficwiki.book.BookEnv;
import org.chobit.ficwiki.workbench.MemoryRepository;
import org.chobit.ficwiki.workbench.MemoryStoreFactory;
import org.chobit.ficwiki.workbench.WorkbenchService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * 图书区的**审稿**三页：章节过目、人物判定、关系判定。
 *
 * <p>2026-12-06 分区改造时从 {@code /workbench/*} 搬到这里 —— 工作台只负责"把原料变成可审的东西"，
 * 审的是成品内容，属于图书区。旧地址保留 302 兜底。
 *
 * <p>刻意不用前端 SPA + JSON 接口那一套：这是本地审稿工具，页面数据就是 {@code content/books/<code>}
 * 的当前快照，服务端一次渲染完最直观，也不需要为一个筛选框引一个前端框架。
 *
 * <p><b>一切按书</b>：每个页面先由 {@link CurrentBook} 定出当前书（{@code ?book=} &gt; Cookie &gt; 第一本），
 * 记忆再从 {@link MemoryStoreFactory} 按书取。写操作也一样 —— 表单里带隐藏的 {@code book}，
 * 一旦落到别的书上就是错数据，所以宁可在没有书时直接回工作台的空态页，也不猜。
 *
 * <p>写操作一律 POST → 302 回原列表（带回原有筛选参数与书），刷新页面不会重复提交。
 */
@Controller
public class WorkbenchController {

    private final WorkbenchService service;
    private final MemoryStoreFactory memoryStores;
    private final CurrentBook currentBook;

    public WorkbenchController(WorkbenchService service,
                               MemoryStoreFactory memoryStores,
                               CurrentBook currentBook) {
        this.service = service;
        this.memoryStores = memoryStores;
        this.currentBook = currentBook;
    }

    // ---------------------------------------------------------------- 页面

    @GetMapping("/book/review/chapters")
    public String chapters(@RequestParam(name = "volume", required = false) String volume,
                           @RequestParam(name = "status", required = false) String status,
                           @RequestParam(name = "q", required = false) String q,
                           HttpServletRequest request, Model model) {
        BookEnv book = currentBook.resolve(request);
        if (book == null) {
            return "redirect:/workbench";
        }
        WorkbenchService.Snapshot snapshot = service.snapshot(book);
        String v = orDefault(volume, "all");
        String s = orDefault(status, "all");
        String query = orDefault(q, "");
        model.addAttribute("active", "review");
        model.addAttribute("tab", "chapters");
        model.addAttribute("pageTitle", "章节过目");
        model.addAttribute("rows", service.filterChapters(snapshot, v, s, query));
        model.addAttribute("volumes", snapshot.volumes());
        model.addAttribute("stats", snapshot.stats());
        model.addAttribute("volume", v);
        model.addAttribute("status", s);
        model.addAttribute("q", query);
        model.addAttribute("back", backUrl("/book/review/chapters", book, v, s, query));
        return "workbench/chapters";
    }

    @GetMapping("/book/review/people")
    public String people(@RequestParam(name = "filter", required = false) String filter,
                         @RequestParam(name = "q", required = false) String q,
                         HttpServletRequest request, Model model) {
        BookEnv book = currentBook.resolve(request);
        if (book == null) {
            return "redirect:/workbench";
        }
        WorkbenchService.Snapshot snapshot = service.snapshot(book);
        String f = orDefault(filter, "active");
        String query = orDefault(q, "");
        model.addAttribute("active", "review");
        model.addAttribute("tab", "people");
        model.addAttribute("pageTitle", "人物判定");
        model.addAttribute("rows", service.filterPeople(snapshot, f, query));
        model.addAttribute("candidates", service.aliasCandidates(snapshot));
        model.addAttribute("stats", snapshot.stats());
        model.addAttribute("filter", f);
        model.addAttribute("q", query);
        model.addAttribute("back", backUrl("/book/review/people", book, f, null, query));
        return "workbench/people";
    }

    @GetMapping("/book/review/relations")
    public String relations(@RequestParam(name = "kind", required = false) String kind,
                            @RequestParam(name = "decision", required = false) String decision,
                            HttpServletRequest request, Model model) {
        BookEnv book = currentBook.resolve(request);
        if (book == null) {
            return "redirect:/workbench";
        }
        WorkbenchService.Snapshot snapshot = service.snapshot(book);
        String k = orDefault(kind, "all");
        String d = orDefault(decision, "active");
        model.addAttribute("active", "review");
        model.addAttribute("tab", "relations");
        model.addAttribute("pageTitle", "关系判定");
        model.addAttribute("rows", service.filterRelations(snapshot, k, d));
        model.addAttribute("kinds", org.chobit.ficwiki.ai.ExtractionSchema.RELATION_KINDS);
        model.addAttribute("stats", snapshot.stats());
        model.addAttribute("kind", k);
        model.addAttribute("decision", d);
        model.addAttribute("back", backUrl("/book/review/relations", book, k, d, null));
        return "workbench/relations";
    }

    // ---------------------------------------------------------------- 写操作

    @PostMapping("/book/review/people/decide")
    public String decidePerson(@RequestParam String name,
                               @RequestParam(defaultValue = "") String decision,
                               @RequestParam(name = "aliasOf", defaultValue = "") String aliasOf,
                               @RequestParam(defaultValue = "") String note,
                               @RequestParam(name = "back", defaultValue = "/book/review/people") String back,
                               HttpServletRequest request) {
        MemoryRepository memory = memoryStores.forBook(currentBook.resolve(request));
        try {
            memory.update(m -> m.decidePerson(name, decision, aliasOf, note));
        } catch (IllegalArgumentException | IOException e) {
            return redirect(back, "error", e.getMessage());
        }
        return redirect(back, "ok", "已记录「" + name + "」的判定");
    }

    @PostMapping("/book/review/relations/decide")
    public String decideRelation(@RequestParam String key,
                                 @RequestParam(defaultValue = "") String decision,
                                 @RequestParam(defaultValue = "") String note,
                                 @RequestParam(name = "back", defaultValue = "/book/review/relations") String back,
                                 HttpServletRequest request) {
        MemoryRepository memory = memoryStores.forBook(currentBook.resolve(request));
        try {
            memory.update(m -> m.decideRelation(key, decision, note));
        } catch (IllegalArgumentException | IOException e) {
            return redirect(back, "error", e.getMessage());
        }
        return redirect(back, "ok", "已记录关系判定");
    }

    @PostMapping("/book/review/chapters/review")
    public String reviewChapter(@RequestParam String id,
                                @RequestParam(defaultValue = "false") boolean reviewed,
                                @RequestParam(defaultValue = "") String note,
                                @RequestParam(name = "back", defaultValue = "/book/review/chapters") String back,
                                HttpServletRequest request) {
        MemoryRepository memory = memoryStores.forBook(currentBook.resolve(request));
        try {
            memory.update(m -> m.reviewChapter(id, reviewed, note));
        } catch (IOException e) {
            return redirect(back, "error", "写记忆失败: " + e.getMessage());
        }
        return redirect(back, "ok", reviewed ? id + " 标记为已过目" : id + " 取消已过目");
    }

    // ---------------------------------------------------------------- 旧地址

    /**
     * 审稿从「工作台」搬到「图书区」（2026-12-06 分区改造）。旧书签不能死，一律 302 到新地址，
     * 查询串原样带过去（筛选条件丢了等于把人送回列表头，比 404 更烦）。
     */
    @GetMapping({"/workbench/chapters", "/workbench/people", "/workbench/relations"})
    public String legacyReviewRedirect(HttpServletRequest request) {
        String path = request.getRequestURI().replace("/workbench/", "/book/review/");
        String query = request.getQueryString();
        return "redirect:" + path + (query == null || query.isBlank() ? "" : "?" + query);
    }

    // ---------------------------------------------------------------- 工具

    private static String orDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    /**
     * PRG 重定向。
     *
     * <p>两个坑都踩过：
     * <ul>
     *   <li>{@code fromPath(back)} 会把 {@code ?} 当成路径字符编码成 {@code %3F}，筛选条件整条作废；</li>
     *   <li>回跳串里带中文（如 {@code q=黄}）时不做编码，Tomcat 会因非 ASCII 直接<b>不发 Location 头</b>，
     *       表现为"302 但页面不动"。</li>
     * </ul>
     * 所以先用 {@code fromUriString} 正确解析出 path 与 query，再统一 encode 成纯 ASCII，
     * 最后追加提示消息。
     */
    static String redirect(String back, String flash, String message) {
        String raw = isInternal(back) ? back : "/workbench";
        String target = UriComponentsBuilder.fromUriString(raw)
                .build().encode(StandardCharsets.UTF_8).toUriString();
        if (message == null || message.isBlank()) {
            return "redirect:" + target;
        }
        String separator = target.contains("?") ? "&" : "?";
        return "redirect:" + target + separator + flash + "="
                + URLEncoder.encode(message, StandardCharsets.UTF_8);
    }

    /**
     * 回跳只认站内两个区（{@code /workbench} 与 {@code /book/}）。
     *
     * <p>白名单而不是"看起来像路径就放行"：{@code //evil.com} 会让浏览器跳到外站，
     * PRG 就变成了开放重定向。分区改造后审稿页在 {@code /book/review/*} 下，
     * 这里若还死认 {@code /workbench} 前缀，每次判定都会把人甩回工作台首页。
     */
    private static boolean isInternal(String back) {
        return back != null && back.startsWith("/")
                && (back.startsWith("/workbench") || back.startsWith("/book/"));
    }

    /** 回跳串：书在最前，保证筛选后的链接不会跳到别的书上。 */
    static String backUrl(String path, BookEnv book, String first, String second, String query) {
        UriComponentsBuilder builder = UriComponentsBuilder.fromPath(path);
        if (book != null) {
            builder.queryParam(org.chobit.ficwiki.book.BookResolver.PARAM, book.code());
        }
        if (first != null && !first.isBlank()) {
            builder.queryParam(firstParam(path), first);
        }
        if (second != null && !second.isBlank()) {
            builder.queryParam(secondParam(path), second);
        }
        if (query != null && !query.isBlank()) {
            builder.queryParam("q", query);
        }
        return builder.build().encode().toUriString();
    }

    private static String firstParam(String path) {
        if (path.endsWith("/relations")) {
            return "kind";
        }
        return path.endsWith("/people") ? "filter" : "volume";
    }

    private static String secondParam(String path) {
        return path.endsWith("/relations") ? "decision" : "status";
    }
}

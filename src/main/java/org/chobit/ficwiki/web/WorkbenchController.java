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
 * 工作台：Spring Boot 服务端渲染，表单提交 + 重定向（PRG）。
 *
 * <p>刻意不用前端 SPA + JSON 接口那一套：这是本地审稿工具，页面数据就是 {@code content/books/<code>}
 * 的当前快照，服务端一次渲染完最直观，也不需要为一个筛选框引一个前端框架。
 *
 * <p><b>一切按书</b>：每个页面先由 {@link CurrentBook} 定出当前书（{@code ?book=} &gt; Cookie &gt; 第一本），
 * 记忆再从 {@link MemoryStoreFactory} 按书取。写操作也一样 —— 表单里带隐藏的 {@code book}，
 * 一旦落到别的书上就是错数据，所以宁可在没有书时直接回总览，也不猜。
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

    @GetMapping("/workbench")
    public String overview(HttpServletRequest request, Model model) {
        model.addAttribute("active", "workbench");
        model.addAttribute("pageTitle", "工作台");
        model.addAttribute("tab", "overview");
        BookEnv book = currentBook.resolve(request);
        if (book == null) {
            return "workbench/overview";
        }
        WorkbenchService.Snapshot snapshot = service.snapshot(book);
        MemoryRepository memory = memoryStores.forBook(book);
        model.addAttribute("stats", snapshot.stats());
        model.addAttribute("settings", service.settingsView());
        model.addAttribute("memoryPath", memory.describe());
        model.addAttribute("memoryExists", memory.exists());
        model.addAttribute("bookBuild", book.build());
        return "workbench/overview";
    }

    @GetMapping("/workbench/chapters")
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
        model.addAttribute("active", "workbench");
        model.addAttribute("tab", "chapters");
        model.addAttribute("pageTitle", "章节 · 工作台");
        model.addAttribute("rows", service.filterChapters(snapshot, v, s, query));
        model.addAttribute("volumes", snapshot.volumes());
        model.addAttribute("stats", snapshot.stats());
        model.addAttribute("volume", v);
        model.addAttribute("status", s);
        model.addAttribute("q", query);
        model.addAttribute("back", backUrl("/workbench/chapters", book, v, s, query));
        return "workbench/chapters";
    }

    @GetMapping("/workbench/people")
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
        model.addAttribute("active", "workbench");
        model.addAttribute("tab", "people");
        model.addAttribute("pageTitle", "人物 · 工作台");
        model.addAttribute("rows", service.filterPeople(snapshot, f, query));
        model.addAttribute("candidates", service.aliasCandidates(snapshot));
        model.addAttribute("stats", snapshot.stats());
        model.addAttribute("filter", f);
        model.addAttribute("q", query);
        model.addAttribute("back", backUrl("/workbench/people", book, f, null, query));
        return "workbench/people";
    }

    @GetMapping("/workbench/relations")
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
        model.addAttribute("active", "workbench");
        model.addAttribute("tab", "relations");
        model.addAttribute("pageTitle", "关系 · 工作台");
        model.addAttribute("rows", service.filterRelations(snapshot, k, d));
        model.addAttribute("kinds", org.chobit.ficwiki.ai.ExtractionSchema.RELATION_KINDS);
        model.addAttribute("stats", snapshot.stats());
        model.addAttribute("kind", k);
        model.addAttribute("decision", d);
        model.addAttribute("back", backUrl("/workbench/relations", book, k, d, null));
        return "workbench/relations";
    }

    // ---------------------------------------------------------------- 写操作

    @PostMapping("/workbench/people/decide")
    public String decidePerson(@RequestParam String name,
                               @RequestParam(defaultValue = "") String decision,
                               @RequestParam(name = "aliasOf", defaultValue = "") String aliasOf,
                               @RequestParam(defaultValue = "") String note,
                               @RequestParam(name = "back", defaultValue = "/workbench/people") String back,
                               HttpServletRequest request) {
        MemoryRepository memory = memoryStores.forBook(currentBook.resolve(request));
        try {
            memory.update(m -> m.decidePerson(name, decision, aliasOf, note));
        } catch (IllegalArgumentException | IOException e) {
            return redirect(back, "error", e.getMessage());
        }
        return redirect(back, "ok", "已记录「" + name + "」的判定");
    }

    @PostMapping("/workbench/relations/decide")
    public String decideRelation(@RequestParam String key,
                                 @RequestParam(defaultValue = "") String decision,
                                 @RequestParam(defaultValue = "") String note,
                                 @RequestParam(name = "back", defaultValue = "/workbench/relations") String back,
                                 HttpServletRequest request) {
        MemoryRepository memory = memoryStores.forBook(currentBook.resolve(request));
        try {
            memory.update(m -> m.decideRelation(key, decision, note));
        } catch (IllegalArgumentException | IOException e) {
            return redirect(back, "error", e.getMessage());
        }
        return redirect(back, "ok", "已记录关系判定");
    }

    @PostMapping("/workbench/chapters/review")
    public String reviewChapter(@RequestParam String id,
                                @RequestParam(defaultValue = "false") boolean reviewed,
                                @RequestParam(defaultValue = "") String note,
                                @RequestParam(name = "back", defaultValue = "/workbench/chapters") String back,
                                HttpServletRequest request) {
        MemoryRepository memory = memoryStores.forBook(currentBook.resolve(request));
        try {
            memory.update(m -> m.reviewChapter(id, reviewed, note));
        } catch (IOException e) {
            return redirect(back, "error", "写记忆失败: " + e.getMessage());
        }
        return redirect(back, "ok", reviewed ? id + " 标记为已过目" : id + " 取消已过目");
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
        String raw = back != null && back.startsWith("/workbench") ? back : "/workbench";
        String target = UriComponentsBuilder.fromUriString(raw)
                .build().encode(StandardCharsets.UTF_8).toUriString();
        if (message == null || message.isBlank()) {
            return "redirect:" + target;
        }
        String separator = target.contains("?") ? "&" : "?";
        return "redirect:" + target + separator + flash + "="
                + URLEncoder.encode(message, StandardCharsets.UTF_8);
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

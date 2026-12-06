package org.chobit.ficwiki.web;

import jakarta.servlet.http.HttpServletRequest;
import org.chobit.ficwiki.book.BookEnv;
import org.chobit.ficwiki.book.BookMetaLoader;
import org.chobit.ficwiki.book.BookResolver;
import org.chobit.ficwiki.command.BuildCommand;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * 图书区的"这一本"操作：元数据维护 + 生成站点。
 *
 * <p>与工作台区的分界：这里动的是**已有一本书的内容与产物**，不负责造原料（导入/抽取在工作台）。
 * 章节、卷结构、审稿、词条各有自己的控制器，共同点只是同一套导航。
 */
@Controller
public class BookZoneController {

    private static final DateTimeFormatter TS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());

    private final CurrentBook currentBook;
    private final BookMetaLoader metaLoader;
    private final BuildCommand buildCommand;

    public BookZoneController(CurrentBook currentBook,
                              BookMetaLoader metaLoader,
                              BuildCommand buildCommand) {
        this.currentBook = currentBook;
        this.metaLoader = metaLoader;
        this.buildCommand = buildCommand;
    }

    // ---------------------------------------------------------------- 元数据

    @GetMapping("/book/meta")
    public String meta(@RequestParam(name = "saved", required = false) String saved,
                       HttpServletRequest request, Model model) {
        BookEnv book = currentBook.resolve(request);
        fillMeta(model, book, BookForm.of(book), List.of(), saved);
        return "config";
    }

    @PostMapping("/book/meta")
    public String saveMeta(@ModelAttribute("bookForm") BookForm form,
                           HttpServletRequest request, Model model) {
        BookEnv book = currentBook.resolve(request);
        if (book == null) {
            return "redirect:/workbench";
        }
        List<String> errors = new ArrayList<>();
        var meta = form.toMeta(book, errors);
        if (errors.isEmpty()) {
            try {
                metaLoader.save(book.paths(), meta);
                return "redirect:/book/meta?book=" + encode(book.code()) + "&saved=book";
            } catch (IOException e) {
                errors.add("写盘失败: " + e.getMessage());
            }
        }
        fillMeta(model, book, form, errors, null);
        return "config";
    }

    // ---------------------------------------------------------------- 生成

    /**
     * 生成走同步：整本 130 章 + 44 词条是 1 秒级（实测），为它造任务页反而多一层跳转。
     * 失败时把退出码带回去，不吞。
     */
    @PostMapping("/book/build")
    public String build(HttpServletRequest request) {
        BookEnv book = currentBook.resolve(request);
        if (book == null) {
            return "redirect:/workbench";
        }
        String[] argv = {"--book=" + book.code()};
        int code = buildCommand.run(new DefaultApplicationArguments(argv));
        if (code != 0) {
            return "redirect:/preview?book=" + encode(book.code())
                    + "&error=" + encode("生成失败（退出码 " + code + "）");
        }
        return "redirect:/preview?book=" + encode(book.code()) + "&built=1";
    }

    // ---------------------------------------------------------------- 装配

    private void fillMeta(Model model, BookEnv book, BookForm form,
                          List<String> errors, String saved) {
        model.addAttribute("active", "meta");
        model.addAttribute("tab", "meta");
        model.addAttribute("pageTitle", "图书信息");
        model.addAttribute("showModel", false);
        model.addAttribute("showBook", true);
        model.addAttribute("bookForm", form);
        model.addAttribute("bookErrors", errors);
        model.addAttribute("saved", saved);
        if (book != null) {
            Path file = book.paths().bookFile();
            model.addAttribute("bookPath", file.toString());
            model.addAttribute("bookExists", Files.isRegularFile(file));
            model.addAttribute("bookModified", modified(file));
            model.addAttribute("bookBuild", book.build());
        }
    }

    private static String modified(Path file) {
        try {
            Instant instant = Files.getLastModifiedTime(file).toInstant();
            return TS.format(instant);
        } catch (IOException e) {
            return "—";
        }
    }

    private static String encode(String text) {
        return java.net.URLEncoder.encode(text == null ? "" : text, StandardCharsets.UTF_8);
    }
}

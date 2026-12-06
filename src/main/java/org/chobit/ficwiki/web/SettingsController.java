package org.chobit.ficwiki.web;

import jakarta.servlet.http.HttpServletRequest;
import org.chobit.ficwiki.ai.OllamaClient;
import org.chobit.ficwiki.book.BookEnv;
import org.chobit.ficwiki.book.BookException;
import org.chobit.ficwiki.book.BookMetaLoader;
import org.chobit.ficwiki.book.BookResolver;
import org.chobit.ficwiki.book.BookService;
import org.chobit.ficwiki.settings.ModelSettings;
import org.chobit.ficwiki.settings.StudioSettingsStore;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * 配置页：<b>模型是全局的</b>（用户目录的 {@code .fic-wiki/<项目>/studio.yml}），<b>生成配置按书</b>（{@code book.yml}）。
 *
 * <p>为什么这样切：模型属于「这台机器上装了什么」，换书不该变；发布前缀、是否渲染正文、
 * 校验门槛属于「这本书怎么发」，两本书各写各的。两件事放一张页面上是因为它们的改动动机相同
 * （都在回答「跑 extract / build 用什么参数」），分两页反而要来回跳。
 *
 * <p>保存只落盘、不做热重载：命令每次启动都重新读配置；studio 页面每次渲染也重新读。
 */
@Controller
public class SettingsController {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
            .withZone(ZoneId.systemDefault());

    private final StudioSettingsStore store;
    private final OllamaClient ollama;
    private final BookMetaLoader metaLoader;
    private final BookService bookService;
    private final CurrentBook currentBook;

    public SettingsController(StudioSettingsStore store,
                              OllamaClient ollama,
                              BookMetaLoader metaLoader,
                              BookService bookService,
                              CurrentBook currentBook) {
        this.store = store;
        this.ollama = ollama;
        this.metaLoader = metaLoader;
        this.bookService = bookService;
        this.currentBook = currentBook;
    }

    @GetMapping("/settings")
    public String settings(@RequestParam(name = "saved", required = false) String saved,
                           @RequestParam(name = "createError", required = false) String createError,
                           HttpServletRequest request, Model model) {
        BookEnv book = currentBook.resolve(request);
        ModelSettings settings = store.load();
        fill(model, book, settings, BookForm.of(book),
                ollama.listModels(settings.getBaseUrl()), List.of(), List.of(), saved, createError);
        return "settings";
    }

    // ---------------------------------------------------------------- 模型（全局）

    @PostMapping("/settings/model")
    public String saveModel(@ModelAttribute("settings") ModelSettings form,
                            HttpServletRequest request, Model model) {
        BookEnv book = currentBook.resolve(request);
        List<String> errors = store.validate(form);
        if (!errors.isEmpty()) {
            fill(model, book, form, BookForm.of(book), ollama.listModels(form.getBaseUrl()),
                    errors, List.of(), null, null);
            return "settings";
        }
        try {
            store.save(form);
        } catch (IOException e) {
            fill(model, book, form, BookForm.of(book), ollama.listModels(form.getBaseUrl()),
                    List.of("写盘失败: " + e.getMessage()), List.of(), null, null);
            return "settings";
        }
        return backToSettings(book, "model");
    }

    // ---------------------------------------------------------------- 生成配置（按书）

    @PostMapping("/settings/book")
    public String saveBook(@ModelAttribute("bookForm") BookForm form,
                           HttpServletRequest request, Model model) {
        BookEnv book = currentBook.resolve(request);
        if (book == null) {
            return "redirect:/settings";
        }
        List<String> errors = new ArrayList<>();
        var meta = form.toMeta(book, errors);
        if (!errors.isEmpty()) {
            ModelSettings settings = store.load();
            fill(model, book, settings, form, ollama.listModels(settings.getBaseUrl()),
                    List.of(), errors, null, null);
            return "settings";
        }
        try {
            metaLoader.save(book.paths(), meta);
        } catch (IOException e) {
            ModelSettings settings = store.load();
            fill(model, book, settings, form, ollama.listModels(settings.getBaseUrl()),
                    List.of(), List.of("写盘失败: " + e.getMessage()), null, null);
            return "settings";
        }
        return backToSettings(book, "book");
    }

    // ---------------------------------------------------------------- 建书

    @PostMapping("/settings/books/create")
    public String createBook(@RequestParam(defaultValue = "") String code,
                             @RequestParam(defaultValue = "") String title,
                             @RequestParam(defaultValue = "") String author) {
        try {
            var created = bookService.create(code, title, author);
            // 建完直接切过去，省得再让人在下拉里找一遍
            return "redirect:/settings?book=" + created.code() + "&saved=created";
        } catch (BookException e) {
            return "redirect:/settings?createError="
                    + java.net.URLEncoder.encode(e.getMessage(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    // ---------------------------------------------------------------- 装配视图

    private void fill(Model model, BookEnv book, ModelSettings settings, BookForm bookForm,
                      OllamaClient.TagsResult tags, List<String> modelErrors,
                      List<String> bookErrors, String saved, String createError) {
        model.addAttribute("active", "settings");
        model.addAttribute("pageTitle", "配置");
        model.addAttribute("settings", settings);
        model.addAttribute("bookForm", bookForm);
        model.addAttribute("tags", tags);
        model.addAttribute("modelErrors", modelErrors);
        model.addAttribute("bookErrors", bookErrors);
        model.addAttribute("saved", saved);
        model.addAttribute("createError", createError);

        model.addAttribute("configPath", store.file().toString());
        model.addAttribute("configExists", store.exists());
        model.addAttribute("configModified", text(store.lastModified()));

        if (book != null) {
            Path bookFile = book.paths().bookFile();
            model.addAttribute("bookPath", bookFile.toString());
            model.addAttribute("bookExists", Files.isRegularFile(bookFile));
            model.addAttribute("bookModified", text(modified(bookFile)));
            model.addAttribute("bookBuild", book.build());
        }
    }

    /** 回跳时把书带上，否则多书环境下保存完会被切回第一本。 */
    private static String backToSettings(BookEnv book, String what) {
        String suffix = "&saved=" + what;
        return book == null
                ? "redirect:/settings?saved=" + what
                : "redirect:/settings?" + BookResolver.PARAM + "=" + book.code() + suffix;
    }

    private static Instant modified(Path file) {
        try {
            return Files.getLastModifiedTime(file).toInstant();
        } catch (IOException e) {
            return null;
        }
    }

    private static String text(Instant instant) {
        return instant == null ? "—" : TS.format(instant);
    }
}

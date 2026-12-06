package org.chobit.ficwiki.web;

import jakarta.servlet.http.HttpServletRequest;
import org.chobit.ficwiki.ai.LocalResultStore;
import org.chobit.ficwiki.book.BookCatalog;
import org.chobit.ficwiki.book.BookEnv;
import org.chobit.ficwiki.book.BookException;
import org.chobit.ficwiki.book.BookPaths;
import org.chobit.ficwiki.book.BookRef;
import org.chobit.ficwiki.book.BookService;
import org.chobit.ficwiki.command.ExtractCommand;
import org.chobit.ficwiki.command.ImportCommand;
import org.chobit.ficwiki.command.MergeCommand;
import org.chobit.ficwiki.settings.ModelSettings;
import org.chobit.ficwiki.settings.StudioSettingsStore;
import org.chobit.ficwiki.ai.OllamaClient;
import org.chobit.ficwiki.wiki.EntityStore;
import org.chobit.ficwiki.workbench.MemoryRepository;
import org.chobit.ficwiki.workbench.MemoryStoreFactory;
import org.chobit.ficwiki.workbench.WorkbenchMemory;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 工作台区：**生产**这一侧，全局视角，跟"这本书长什么样"无关。
 *
 * <p>四个入口：书库（看所有书与进度）、图书导入（txt → 章节）、初始化流水线（抽取 / 归并）、模型配置。
 * 词条内容与发布在图书区（{@code /book/*} 与 {@code /graph}），两个区的职责不重叠 ——
 * 工作台负责"把原料变成可审的东西"，图书区负责"把可审的东西变成成品"。
 *
 * <p><b>长任务一律异步</b>：抽取整本几十分钟，压在 HTTP 上必然超时。任务提交给 {@link TaskRunner}，
 * 页面跳到 {@code /tasks/{id}} 看日志。导入和生成是秒级，同步跑完直接回显结果。
 */
@Controller
public class WorkspaceController {

    private final BookCatalog catalog;
    private final BookService bookService;
    private final CurrentBook currentBook;
    private final EntityStore entityStore;
    private final MemoryStoreFactory memoryStores;
    private final LocalResultStore resultStore;
    private final ImportCommand importCommand;
    private final ExtractCommand extractCommand;
    private final MergeCommand mergeCommand;
    private final TaskRunner tasks;
    private final StudioSettingsStore settingsStore;
    private final OllamaClient ollama;

    public WorkspaceController(BookCatalog catalog,
                               BookService bookService,
                               CurrentBook currentBook,
                               EntityStore entityStore,
                               MemoryStoreFactory memoryStores,
                               LocalResultStore resultStore,
                               ImportCommand importCommand,
                               ExtractCommand extractCommand,
                               MergeCommand mergeCommand,
                               TaskRunner tasks,
                               StudioSettingsStore settingsStore,
                               OllamaClient ollama) {
        this.catalog = catalog;
        this.bookService = bookService;
        this.currentBook = currentBook;
        this.entityStore = entityStore;
        this.memoryStores = memoryStores;
        this.resultStore = resultStore;
        this.importCommand = importCommand;
        this.extractCommand = extractCommand;
        this.mergeCommand = mergeCommand;
        this.tasks = tasks;
        this.settingsStore = settingsStore;
        this.ollama = ollama;
    }

    /** 书库里的一行：文件计数都是扫目录得到的，不解析内容，首页才能快。 */
    public record BookRow(String code, String title, String author, String status,
                          int chapters, int extracted, int entities) {

        public int extractPercent() {
            return chapters == 0 ? 0 : (int) Math.round(extracted * 100.0 / chapters);
        }
    }

    // ---------------------------------------------------------------- 书库

    @GetMapping("/workbench")
    public String home(Model model) {
        List<BookRow> rows = new ArrayList<>();
        for (BookRef ref : catalog.all()) {
            BookPaths paths = catalog.paths(ref.code());
            rows.add(new BookRow(ref.code(), ref.title(), ref.author(), ref.status(),
                    ref.chapters(), extractedCount(paths), entities(ref.code())));
        }
        model.addAttribute("active", "workbench");
        model.addAttribute("tab", "home");
        model.addAttribute("pageTitle", "工作台");
        model.addAttribute("books", rows);
        model.addAttribute("settings", settingsStore.load());
        model.addAttribute("running", tasks.running());
        model.addAttribute("recentTasks", tasks.recent().reversed().stream().limit(5).toList());
        return "workbench/home";
    }

    // ---------------------------------------------------------------- 导入

    @GetMapping("/workbench/import")
    public String importPage(@RequestParam(name = "source", required = false) String source,
                             @RequestParam(name = "ok", required = false) String ok,
                             @RequestParam(name = "error", required = false) String error,
                             HttpServletRequest request, Model model) {
        BookEnv book = currentBook.resolve(request);
        model.addAttribute("active", "workbench");
        model.addAttribute("tab", "import");
        model.addAttribute("pageTitle", "图书导入");
        model.addAttribute("books", catalog.all());
        model.addAttribute("current", book);
        model.addAttribute("source", source == null ? "" : source);
        model.addAttribute("ok", ok);
        model.addAttribute("error", error);
        return "workbench/import";
    }

    /**
     * 导入同步执行：读 txt + 切章 + 写 130 个文件是秒级动作，没必要为它造一个任务页。
     * 真正会超时的抽取/归并在流水线页走异步。
     */
    @PostMapping("/workbench/import")
    public String doImport(@RequestParam(defaultValue = "") String source,
                           @RequestParam(defaultValue = "") String book,
                           @RequestParam(defaultValue = "") String title,
                           @RequestParam(defaultValue = "") String author,
                           @RequestParam(name = "force", defaultValue = "false") boolean force,
                           HttpServletRequest request) {
        String src = source.strip();
        if (src.isEmpty()) {
            return "redirect:/workbench/import?error=" + encode("源文件路径不能为空");
        }
        Path file = Path.of(src);
        if (!Files.isRegularFile(file)) {
            return "redirect:/workbench/import?error=" + encode("找不到源文件：" + src);
        }

        List<String> argv = new ArrayList<>();
        argv.add("--source=" + src);
        if (!book.isBlank()) {
            argv.add("--book=" + book.strip());
        }
        if (!title.isBlank()) {
            argv.add("--title=" + title.strip());
        }
        if (!author.isBlank()) {
            argv.add("--author=" + author.strip());
        }
        if (force) {
            argv.add("--force");
        }

        int code = importCommand.run(new DefaultApplicationArguments(argv.toArray(String[]::new)));
        if (code != 0) {
            String msg = code == 64 ? "参数或书目有问题（退出码 64）" : "导入失败（退出码 " + code + "）";
            return "redirect:/workbench/import?source=" + encode(src) + "&error=" + encode(msg);
        }

        // 留空的 book 交给导入命令按「当前书」规则处理；重定向目标要跟上，否则页面会跳到别的书上。
        BookEnv resolved = currentBook.resolve(request);
        String target = book.isBlank() ? (resolved == null ? "" : resolved.code()) : book.strip();
        return "redirect:/workbench/pipeline?book=" + encode(target)
                + "&ok=" + encode("已导入正文，章节文件数 " + chapterCount(target));
    }

    private String chapterCount(String bookCode) {
        if (bookCode == null || bookCode.isBlank()) {
            return "0";
        }
        try (var stream = Files.list(catalog.paths(bookCode).chapters())) {
            return String.valueOf(stream.filter(p -> p.getFileName().toString().endsWith(".md")).count());
        } catch (IOException | RuntimeException e) {
            return "0";
        }
    }

    @PostMapping("/workbench/books/create")
    public String createBook(@RequestParam(defaultValue = "") String code,
                             @RequestParam(defaultValue = "") String title,
                             @RequestParam(defaultValue = "") String author) {
        try {
            BookRef created = bookService.create(code, title, author);
            return "redirect:/workbench/import?book=" + encode(created.code())
                    + "&ok=" + encode("已建书「" + created.title() + "」，下一步导入正文");
        } catch (BookException e) {
            return "redirect:/workbench/import?error=" + encode(e.getMessage());
        }
    }

    // ---------------------------------------------------------------- 初始化流水线

    @GetMapping("/workbench/pipeline")
    public String pipeline(@RequestParam(name = "ok", required = false) String ok,
                           @RequestParam(name = "error", required = false) String error,
                           HttpServletRequest request, Model model) {
        BookEnv book = currentBook.resolve(request);
        model.addAttribute("active", "workbench");
        model.addAttribute("tab", "pipeline");
        model.addAttribute("pageTitle", "初始化处理");
        model.addAttribute("books", catalog.all());
        model.addAttribute("current", book);
        model.addAttribute("ok", ok);
        model.addAttribute("error", error);
        model.addAttribute("running", tasks.running());
        model.addAttribute("recentTasks", tasks.recent().reversed().stream().limit(8).toList());

        if (book != null) {
            int chapters = book.ref().chapters();
            int extracted = extractedCount(book.paths());
            model.addAttribute("chapters", chapters);
            model.addAttribute("extracted", extracted);
            model.addAttribute("entities", entities(book.code()));
            model.addAttribute("people", memoryCounts(book));
            model.addAttribute("extractPercent", chapters == 0 ? 0
                    : (int) Math.round(extracted * 100.0 / chapters));
        }
        return "workbench/pipeline";
    }

    @PostMapping("/workbench/pipeline/extract")
    public String runExtract(@RequestParam(defaultValue = "") String book,
                             @RequestParam(defaultValue = "") String limit) {
        List<String> argv = baseArgs(book);
        if (!limit.isBlank()) {
            argv.add("--limit=" + limit.strip());
        }
        TaskRunner.SubmitResult result = tasks.submit("AI 抽取", book,
                out -> extractCommand.run(new DefaultApplicationArguments(argv.toArray(String[]::new)), out));
        return taskRedirect(result, book, "已有任务在跑，等它结束");
    }

    @PostMapping("/workbench/pipeline/merge")
    public String runMerge(@RequestParam(defaultValue = "") String book,
                           @RequestParam(name = "force", defaultValue = "false") boolean force) {
        List<String> argv = baseArgs(book);
        if (force) {
            argv.add("--force");
        }
        TaskRunner.SubmitResult result = tasks.submit("归并词条", book,
                out -> mergeCommand.run(new DefaultApplicationArguments(argv.toArray(String[]::new)), out));
        return taskRedirect(result, book, "已有任务在跑，等它结束");
    }

    private String taskRedirect(TaskRunner.SubmitResult result, String book, String busyText) {
        if (result.accepted()) {
            return "redirect:/tasks/" + result.task().id();
        }
        return "redirect:/tasks/" + result.task().id() + "?busy=" + encode(busyText);
    }

    // ---------------------------------------------------------------- 任务

    @GetMapping("/tasks/{id}")
    public String task(@PathVariable String id,
                       @RequestParam(name = "busy", required = false) String busy,
                       Model model) {
        TaskRunner.Snapshot task = tasks.find(id);
        if (task == null) {
            return "redirect:/workbench";
        }
        model.addAttribute("active", "task");
        model.addAttribute("tab", "");
        model.addAttribute("pageTitle", "任务 · " + task.label());
        model.addAttribute("task", task);
        model.addAttribute("busy", busy);
        model.addAttribute("running", tasks.running());
        return "workbench/task";
    }

    // ---------------------------------------------------------------- 模型配置

    @GetMapping("/workbench/model")
    public String modelPage(@RequestParam(name = "saved", required = false) String saved,
                            Model model) {
        ModelSettings settings = settingsStore.load();
        fillModel(model, settings, ollama.listModels(settings.getBaseUrl()), List.of(), saved);
        return "config";
    }

    @PostMapping("/workbench/model")
    public String saveModel(@org.springframework.web.bind.annotation.ModelAttribute("settings") ModelSettings form,
                            Model model) {
        List<String> errors = settingsStore.validate(form);
        if (!errors.isEmpty()) {
            fillModel(model, form, ollama.listModels(form.getBaseUrl()), errors, null);
            return "config";
        }
        try {
            settingsStore.save(form);
        } catch (IOException e) {
            fillModel(model, form, ollama.listModels(form.getBaseUrl()),
                    List.of("写盘失败: " + e.getMessage()), null);
            return "config";
        }
        return "redirect:/workbench/model?saved=model";
    }

    private void fillModel(Model model, ModelSettings settings, OllamaClient.TagsResult tags,
                           List<String> errors, String saved) {
        model.addAttribute("active", "workbench");
        model.addAttribute("tab", "model");
        model.addAttribute("pageTitle", "模型配置");
        model.addAttribute("showModel", true);
        model.addAttribute("showBook", false);
        model.addAttribute("settings", settings);
        model.addAttribute("tags", tags);
        model.addAttribute("modelErrors", errors);
        model.addAttribute("saved", saved);
        model.addAttribute("configPath", settingsStore.file().toString());
        model.addAttribute("configExists", settingsStore.exists());
    }

    // ---------------------------------------------------------------- 工具

    private List<String> baseArgs(String book) {
        List<String> argv = new ArrayList<>();
        if (book != null && !book.isBlank()) {
            argv.add("--book=" + book.strip());
        }
        return argv;
    }

    /** 抽取结果数：数 {@code _ai/local/*.json}，比解析每个结果便宜得多。 */
    private int extractedCount(BookPaths paths) {
        Path dir = resultStore.localDir(paths);
        if (!Files.isDirectory(dir)) {
            return 0;
        }
        try (var stream = Files.list(dir)) {
            return (int) stream.filter(p -> p.getFileName().toString().endsWith(".json")).count();
        } catch (IOException e) {
            return 0;
        }
    }

    private int entities(String bookCode) {
        try {
            return entityStore.count(bookCode);
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /** 判定条数：库不可用时返回 "—"，不假装是 0。 */
    private String memoryCounts(BookEnv book) {
        try {
            MemoryRepository repo = memoryStores.forBook(book);
            if (!repo.available()) {
                return "—";
            }
            WorkbenchMemory memory = repo.load();
            return memory.getPeople().size() + " 人 · " + memory.getRelations().size() + " 关系";
        } catch (RuntimeException e) {
            return "—";
        }
    }

    private static String encode(String text) {
        return java.net.URLEncoder.encode(text == null ? "" : text, StandardCharsets.UTF_8);
    }
}

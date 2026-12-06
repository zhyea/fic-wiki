package org.chobit.ficwiki.web;

import jakarta.servlet.http.HttpServletRequest;
import org.chobit.ficwiki.book.BookEnv;
import org.chobit.ficwiki.book.BookMeta;
import org.chobit.ficwiki.config.WikiProperties;
import org.chobit.ficwiki.content.ChapterLoader;
import org.chobit.ficwiki.content.ContentException;
import org.chobit.ficwiki.model.Chapter;
import org.chobit.ficwiki.model.Entity;
import org.chobit.ficwiki.settings.ModelSettings;
import org.chobit.ficwiki.settings.StudioSettingsStore;
import org.chobit.ficwiki.util.Hashes;
import org.chobit.ficwiki.web.view.StudioViews;
import org.chobit.ficwiki.wiki.EgoGraphBuilder;
import org.chobit.ficwiki.wiki.EntityCatalog;
import org.chobit.ficwiki.wiki.EntityCatalogLoader;
import org.chobit.ficwiki.wiki.EntityImporter;
import org.chobit.ficwiki.wiki.EntityStore;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * studio 只读浏览台：总览看板、章节列表与阅读、卷结构、关系图。
 *
 * <p>只在 {@code --spring.profiles.active=studio} 下由内嵌容器暴露，绑定 127.0.0.1。
 * 数据全部实时读 {@code content/books/<code>}，不缓存 —— 本地工具，正确性优先于吞吐。
 *
 * <p>每页都从 {@link CurrentBook} 取当前书；没有书时统一回工作台的空态页（那里有建书入口），
 * 而不是在/这里抛 {@code 500}。
 */
@Controller
public class StudioController {

    private final ChapterLoader chapterLoader;
    private final EntityCatalogLoader entityCatalogLoader;
    private final EntityImporter entityImporter;
    private final EntityStore entityStore;
    private final StudioSettingsStore settingsStore;
    private final CurrentBook currentBook;
    private final WikiProperties props;

    public StudioController(ChapterLoader chapterLoader,
                            EntityCatalogLoader entityCatalogLoader,
                            EntityImporter entityImporter,
                            EntityStore entityStore,
                            StudioSettingsStore settingsStore,
                            CurrentBook currentBook,
                            WikiProperties props) {
        this.chapterLoader = chapterLoader;
        this.entityCatalogLoader = entityCatalogLoader;
        this.entityImporter = entityImporter;
        this.entityStore = entityStore;
        this.settingsStore = settingsStore;
        this.currentBook = currentBook;
        this.props = props;
    }

    // ---------------------------------------------------------------- 总览

    @GetMapping({"/", "/dashboard"})
    public String dashboard(HttpServletRequest request, Model model) {
        BookEnv book = currentBook.resolve(request);
        if (book == null) {
            return "redirect:/workbench";
        }
        ModelSettings settings = settingsStore.load();

        List<Chapter> chapters = List.of();
        String error = null;
        try {
            chapters = chapterLoader.loadAll(book.paths());
        } catch (ContentException e) {
            error = e.getMessage();
        }

        List<StudioViews.Chapter> rows = chapters.stream().map(StudioController::toRow).toList();

        long totalWords = chapters.stream().mapToLong(Chapter::words).sum();
        int chapterCount = chapters.size();
        int avgWords = chapterCount == 0 ? 0 : (int) (totalWords / chapterCount);

        int maxWords = chapters.stream().mapToInt(Chapter::words).max().orElse(1);
        List<StudioViews.Bar> bars = new ArrayList<>(chapterCount);
        for (int i = 0; i < chapterCount; i++) {
            Chapter c = chapters.get(i);
            bars.add(new StudioViews.Bar(c.id(), c.label(), c.displayTitle(), c.words(),
                    Math.max(1.5, c.words() * 100.0 / maxWords), (i + 1) % 10 == 0));
        }

        Map<Integer, String> volumeTitles = volumeTitles(book.meta());
        List<StudioViews.Volume> volumes = groupVolumes(chapters, volumeTitles, totalWords);

        StudioViews.Chapter longest = chapters.stream()
                .max(Comparator.comparingInt(Chapter::words)).map(StudioController::toRow).orElse(null);
        StudioViews.Chapter shortest = chapters.stream()
                .min(Comparator.comparingInt(Chapter::words)).map(StudioController::toRow).orElse(null);

        int hashWarnings = 0;
        for (Chapter c : chapters) {
            if (c.sourceHash() != null && !c.sourceHash().isBlank()
                    && !Hashes.sha256(c.body()).equals(c.sourceHash())) {
                hashWarnings++;
            }
        }

        EntityCatalog catalog = entityCatalogLoader.load(book.paths());

        model.addAttribute("active", "dashboard");
        model.addAttribute("dashboard", new StudioViews.Dashboard(
                book.title(), book.meta().author(), book.meta().summary(),
                chapterCount, totalWords, volumes.size(),
                avgWords, hashWarnings, catalog.entities().size(), longest, shortest, volumes, bars,
                settings.getModel(), settings.getBaseUrl(), settings.getNumCtx(),
                catalog.entities().size() > 0 || java.nio.file.Files.isDirectory(book.paths().wiki()),
                error));
        model.addAttribute("pageTitle", "总览");
        return "dashboard";
    }

    // ---------------------------------------------------------------- 章节

    @GetMapping("/chapters")
    public String chapters(HttpServletRequest request, Model model) {
        BookEnv book = currentBook.resolve(request);
        if (book == null) {
            return "redirect:/workbench";
        }
        List<Chapter> chapters;
        try {
            chapters = chapterLoader.loadAll(book.paths());
        } catch (ContentException e) {
            model.addAttribute("active", "chapters");
            model.addAttribute("pageTitle", "章节");
            model.addAttribute("error", e.getMessage());
            model.addAttribute("volumes", List.of());
            model.addAttribute("novelTitle", book.title());
            model.addAttribute("totalWordsText", "0");
            model.addAttribute("chapterCount", 0);
            return "chapters";
        }

        Map<Integer, String> volumeTitles = volumeTitles(book.meta());
        long totalWords = chapters.stream().mapToLong(Chapter::words).sum();

        model.addAttribute("active", "chapters");
        model.addAttribute("pageTitle", "章节");
        model.addAttribute("novelTitle", book.title());
        model.addAttribute("volumes", groupVolumes(chapters, volumeTitles, totalWords));
        model.addAttribute("chapterCount", chapters.size());
        model.addAttribute("totalWordsText", String.format("%,d", totalWords));
        return "chapters";
    }

    @GetMapping("/chapters/{id}")
    public String chapter(@PathVariable String id, HttpServletRequest request, Model model) {
        BookEnv book = currentBook.resolve(request);
        if (book == null) {
            return "redirect:/workbench";
        }
        List<Chapter> chapters;
        try {
            chapters = chapterLoader.loadAll(book.paths());
        } catch (ContentException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, e.getMessage());
        }

        int idx = -1;
        for (int i = 0; i < chapters.size(); i++) {
            if (chapters.get(i).id().equals(id)) {
                idx = i;
                break;
            }
        }
        if (idx < 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "章节不存在: " + id);
        }

        Chapter current = chapters.get(idx);
        Map<Integer, String> volumeTitles = volumeTitles(book.meta());

        List<StudioViews.Chapter> siblings = chapters.stream()
                .filter(c -> c.volume() == current.volume())
                .map(StudioController::toRow)
                .toList();

        model.addAttribute("active", "chapters");
        model.addAttribute("pageTitle", current.displayTitle());
        model.addAttribute("novelTitle", book.title());
        model.addAttribute("chapter", new StudioViews.Chapter(
                current.id(), current.label(), current.title(), current.displayTitle(),
                current.order(), current.volume(), current.words(), paragraphs(current.body())));
        model.addAttribute("prev", idx > 0 ? toRow(chapters.get(idx - 1)) : null);
        model.addAttribute("next", idx < chapters.size() - 1 ? toRow(chapters.get(idx + 1)) : null);
        model.addAttribute("siblings", siblings);
        model.addAttribute("volumeTitle", volumeTitle(current.volume(), volumeTitles));
        return "chapter";
    }

    // ---------------------------------------------------------------- 卷结构

    @GetMapping("/volumes")
    public String volumes(HttpServletRequest request, Model model) {
        BookEnv book = currentBook.resolve(request);
        if (book == null) {
            return "redirect:/workbench";
        }
        List<Chapter> chapters;
        try {
            chapters = chapterLoader.loadAll(book.paths());
        } catch (ContentException e) {
            model.addAttribute("active", "volumes");
            model.addAttribute("pageTitle", "卷结构");
            model.addAttribute("error", e.getMessage());
            model.addAttribute("volumes", List.of());
            model.addAttribute("novelTitle", book.title());
            return "volumes";
        }

        Map<Integer, String> volumeTitles = volumeTitles(book.meta());
        long totalWords = chapters.stream().mapToLong(Chapter::words).sum();

        model.addAttribute("active", "volumes");
        model.addAttribute("pageTitle", "卷结构");
        model.addAttribute("novelTitle", book.title());
        model.addAttribute("volumes", groupVolumes(chapters, volumeTitles, totalWords));
        model.addAttribute("totalWordsText", String.format("%,d", totalWords));
        model.addAttribute("chapterCount", chapters.size());
        return "volumes";
    }

    // ---------------------------------------------------------------- 关系图

    @GetMapping("/graph")
    public String graph(HttpServletRequest request, Model model) {
        BookEnv book = currentBook.resolve(request);
        if (book == null) {
            return "redirect:/workbench";
        }
        EntityCatalog catalog = entityCatalogLoader.load(book.paths());

        List<StudioViews.EntityRow> rows = new ArrayList<>();
        for (Entity e : catalog.entities()) {
            rows.add(new StudioViews.EntityRow(e.id(), e.title(),
                    EgoGraphBuilder.initialOf(e.title()),
                    e.type() == null ? "" : e.type().code(),
                    typeLabel(e),
                    e.faction(), EgoGraphBuilder.factionColor(e.faction()),
                    catalog.degree(e.id()), e.relations().size()));
        }
        rows.sort((a, b) -> Integer.compare(b.getDegree(), a.getDegree()));

        model.addAttribute("active", "graph");
        model.addAttribute("pageTitle", "关系图");
        model.addAttribute("novelTitle", book.title());
        model.addAttribute("entities", rows);
        model.addAttribute("errors", catalog.errors());
        model.addAttribute("storedCount", storedCount(book.code()));
        model.addAttribute("dbMode", entityStore.enabled());
        model.addAttribute("wikiPath", props.contentRoot().relativize(book.paths().wiki()).toString()
                .replace('\\', '/'));
        return "graph";
    }

    /** 把 wiki/*.md 导入词条库。只在库里还没有这本书的词条时有意义（关系图页的横幅入口）。 */
    @PostMapping("/graph/import")
    public String importEntities(HttpServletRequest request) {
        BookEnv book = currentBook.resolve(request);
        if (book == null) {
            return "redirect:/workbench";
        }
        try {
            EntityImporter.Result result = entityImporter.run(book.paths(), false);
            return "redirect:/graph?imported=" + result.imported()
                    + "&skipped=" + result.skipped()
                    + "&failed=" + result.errors().size();
        } catch (IOException e) {
            return "redirect:/graph?warn=" + urlEncode(e.getMessage());
        }
    }

    @GetMapping("/graph/{id}")
    public String ego(@PathVariable String id, HttpServletRequest request, Model model) {
        BookEnv book = currentBook.resolve(request);
        if (book == null) {
            return "redirect:/workbench";
        }
        EntityCatalog catalog = entityCatalogLoader.load(book.paths());
        Entity center = catalog.byId().get(id);
        if (center == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "词条不存在: " + id);
        }
        EgoGraphBuilder.EgoLayout layout = EgoGraphBuilder.build(center, catalog);

        model.addAttribute("active", "graph");
        model.addAttribute("pageTitle", center.title() + " 的关系");
        model.addAttribute("novelTitle", book.title());
        model.addAttribute("ego", layout);
        model.addAttribute("errors", catalog.errors());
        return "ego";
    }

    // ---------------------------------------------------------------- 词条编辑

    @GetMapping("/graph/{id}/edit")
    public String editEntity(@PathVariable String id, HttpServletRequest request, Model model) {
        BookEnv book = currentBook.resolve(request);
        if (book == null) {
            return "redirect:/workbench";
        }
        EntityCatalog catalog = entityCatalogLoader.load(book.paths());
        Entity center = catalog.byId().get(id);
        if (center == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "词条不存在: " + id);
        }
        if (!entityStore.enabled()) {
            model.addAttribute("warn", "当前是 file 模式（wiki.memory.mode=file），没有地方保存词条；"
                    + "改成 db 模式后编辑才可用。");
        }
        model.addAttribute("active", "graph");
        model.addAttribute("pageTitle", "编辑 " + center.title());
        model.addAttribute("novelTitle", book.title());
        model.addAttribute("entity", center);
        model.addAttribute("form", EntityForm.of(center));
        model.addAttribute("entities", catalog.entities());
        model.addAttribute("errors", List.of());
        return "entity-edit";
    }

    @PostMapping("/graph/{id}/edit")
    public String saveEntity(@PathVariable String id,
                             @ModelAttribute("form") EntityForm form,
                             HttpServletRequest request, Model model) {
        BookEnv book = currentBook.resolve(request);
        if (book == null) {
            return "redirect:/workbench";
        }
        EntityCatalog catalog = entityCatalogLoader.load(book.paths());
        Entity center = catalog.byId().get(id);
        if (center == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "词条不存在: " + id);
        }

        List<String> errors = new ArrayList<>();
        for (EntityForm.RelationForm rf : form.getRelations()) {
            String target = rf.getTarget() == null ? "" : rf.getTarget().strip();
            if (!target.isEmpty() && !catalog.byId().containsKey(target)) {
                errors.add("关系目标不存在: " + target);
            }
        }
        Entity updated = form.toEntity(center, errors);

        if (errors.isEmpty()) {
            try {
                entityStore.save(book.code(), updated, EntityStore.SOURCE_EDIT);
                return "redirect:/graph/" + id + "?saved=1";
            } catch (IOException e) {
                errors.add("保存失败: " + e.getMessage());
            }
        }

        model.addAttribute("active", "graph");
        model.addAttribute("pageTitle", "编辑 " + center.title());
        model.addAttribute("novelTitle", book.title());
        model.addAttribute("entity", center);
        model.addAttribute("entities", catalog.entities());
        model.addAttribute("errors", errors);
        return "entity-edit";
    }

    // ---------------------------------------------------------------- 工具

    /**
     * 库里这本书有多少条词条。{@code -1} = 库不可用或当前是 file 模式。
     * 这个数只用来决定关系图页要不要显示「还没入库」的横幅，取不到就当没有，不在页面上抛错。
     */
    private int storedCount(String bookCode) {
        if (!entityStore.enabled()) {
            return -1;
        }
        try {
            return entityStore.count(bookCode);
        } catch (DataAccessException e) {
            return -1;
        }
    }

    private static String urlEncode(String text) {
        return java.net.URLEncoder.encode(text == null ? "" : text,
                java.nio.charset.StandardCharsets.UTF_8);
    }

    static Map<Integer, String> volumeTitles(BookMeta meta) {
        Map<Integer, String> titles = new LinkedHashMap<>();
        for (BookMeta.Volume v : meta.volumes()) {
            titles.put(v.index(), v.title());
        }
        return titles;
    }

    static StudioViews.Chapter toRow(Chapter c) {
        return new StudioViews.Chapter(c.id(), c.label(), c.title(), c.displayTitle(),
                c.order(), c.volume(), c.words(), null);
    }

    static List<StudioViews.Volume> groupVolumes(List<Chapter> chapters,
                                                 Map<Integer, String> volumeTitles,
                                                 long totalWords) {
        Map<Integer, List<Chapter>> grouped = new LinkedHashMap<>();
        for (Chapter c : chapters) {
            grouped.computeIfAbsent(c.volume(), k -> new ArrayList<>()).add(c);
        }

        List<StudioViews.Volume> volumes = new ArrayList<>(grouped.size());
        for (Map.Entry<Integer, List<Chapter>> entry : grouped.entrySet()) {
            List<Chapter> list = entry.getValue();
            list.sort(Comparator.comparingInt(Chapter::order));
            long words = list.stream().mapToLong(Chapter::words).sum();
            double share = totalWords == 0 ? 0 : words * 100.0 / totalWords;
            volumes.add(new StudioViews.Volume(entry.getKey(),
                    volumeTitle(entry.getKey(), volumeTitles),
                    list.size(), words,
                    list.get(0).label(), list.get(list.size() - 1).label(),
                    share, list.stream().map(StudioController::toRow).toList()));
        }
        return volumes;
    }

    static String volumeTitle(int index, Map<Integer, String> titles) {
        String named = titles.get(index);
        return named == null || named.isBlank() ? "第" + index + "卷" : named;
    }

    static List<String> paragraphs(String body) {
        if (body == null || body.isBlank()) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        for (String p : body.split("\\n\\s*\\n")) {
            String t = p.strip();
            if (!t.isEmpty()) {
                result.add(t);
            }
        }
        return result;
    }

    private static String typeLabel(Entity e) {
        if (e.type() == null) {
            return "未分类";
        }
        return switch (e.type()) {
            case CHARACTER -> "人物";
            case LOCATION -> "地点";
            case FACTION -> "势力";
            case ITEM -> "物品";
            case EVENT -> "事件";
            case TIMELINE -> "时间线";
        };
    }
}

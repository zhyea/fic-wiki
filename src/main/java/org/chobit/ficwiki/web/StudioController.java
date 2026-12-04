package org.chobit.ficwiki.web;

import org.chobit.ficwiki.config.WikiProperties;
import org.chobit.ficwiki.content.ChapterLoader;
import org.chobit.ficwiki.content.ContentException;
import org.chobit.ficwiki.content.NovelMetaLoader;
import org.chobit.ficwiki.model.Chapter;
import org.chobit.ficwiki.model.Entity;
import org.chobit.ficwiki.model.NovelMeta;
import org.chobit.ficwiki.settings.ModelSettings;
import org.chobit.ficwiki.settings.StudioSettingsStore;
import org.chobit.ficwiki.util.Hashes;
import org.chobit.ficwiki.web.view.StudioViews;
import org.chobit.ficwiki.wiki.EgoGraphBuilder;
import org.chobit.ficwiki.wiki.EntityCatalog;
import org.chobit.ficwiki.wiki.EntityCatalogLoader;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * studio 只读浏览台：总览看板、章节列表与阅读、卷结构、关系图。
 *
 * <p>只在 {@code --spring.profiles.active=studio} 下由内嵌容器暴露，绑定 127.0.0.1。
 * 数据全部实时读 content/，不缓存 —— 本地工具，正确性优先于吞吐。
 */
@Controller
public class StudioController {

    private final ChapterLoader chapterLoader;
    private final NovelMetaLoader novelMetaLoader;
    private final EntityCatalogLoader entityCatalogLoader;
    private final StudioSettingsStore settingsStore;
    private final WikiProperties props;

    public StudioController(ChapterLoader chapterLoader,
                            NovelMetaLoader novelMetaLoader,
                            EntityCatalogLoader entityCatalogLoader,
                            StudioSettingsStore settingsStore,
                            WikiProperties props) {
        this.chapterLoader = chapterLoader;
        this.novelMetaLoader = novelMetaLoader;
        this.entityCatalogLoader = entityCatalogLoader;
        this.settingsStore = settingsStore;
        this.props = props;
    }

    // ---------------------------------------------------------------- 总览

    @GetMapping({"/", "/dashboard"})
    public String dashboard(Model model) {
        NovelMeta meta = novelMetaLoader.load();
        ModelSettings settings = settingsStore.load();

        List<Chapter> chapters = List.of();
        String error = null;
        try {
            chapters = chapterLoader.loadAll();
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

        Map<Integer, String> volumeTitles = new LinkedHashMap<>();
        for (NovelMeta.Volume v : meta.volumes()) {
            volumeTitles.put(v.index(), v.title());
        }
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

        EntityCatalog catalog = entityCatalogLoader.load();

        model.addAttribute("active", "dashboard");
        model.addAttribute("dashboard", new StudioViews.Dashboard(
                meta.title(), meta.author(), meta.summary(), chapterCount, totalWords, volumes.size(),
                avgWords, hashWarnings, catalog.entities().size(), longest, shortest, volumes, bars,
                settings.getModel(), settings.getBaseUrl(), settings.getNumCtx(),
                catalog.entities().size() > 0 || Files.isDirectory(props.wikiPath()), error));
        model.addAttribute("pageTitle", "总览");
        return "dashboard";
    }

    // ---------------------------------------------------------------- 章节

    @GetMapping("/chapters")
    public String chapters(Model model) {
        NovelMeta meta = novelMetaLoader.load();
        List<Chapter> chapters;
        try {
            chapters = chapterLoader.loadAll();
        } catch (ContentException e) {
            model.addAttribute("active", "chapters");
            model.addAttribute("pageTitle", "章节");
            model.addAttribute("error", e.getMessage());
            model.addAttribute("volumes", List.of());
            model.addAttribute("novelTitle", meta.title());
            model.addAttribute("totalWordsText", "0");
            model.addAttribute("chapterCount", 0);
            return "chapters";
        }

        Map<Integer, String> volumeTitles = new LinkedHashMap<>();
        for (NovelMeta.Volume v : meta.volumes()) {
            volumeTitles.put(v.index(), v.title());
        }
        long totalWords = chapters.stream().mapToLong(Chapter::words).sum();

        model.addAttribute("active", "chapters");
        model.addAttribute("pageTitle", "章节");
        model.addAttribute("novelTitle", meta.title());
        model.addAttribute("volumes", groupVolumes(chapters, volumeTitles, totalWords));
        model.addAttribute("chapterCount", chapters.size());
        model.addAttribute("totalWordsText", String.format("%,d", totalWords));
        return "chapters";
    }

    @GetMapping("/chapters/{id}")
    public String chapter(@PathVariable String id, Model model) {
        NovelMeta meta = novelMetaLoader.load();
        List<Chapter> chapters;
        try {
            chapters = chapterLoader.loadAll();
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
        Map<Integer, String> volumeTitles = new LinkedHashMap<>();
        for (NovelMeta.Volume v : meta.volumes()) {
            volumeTitles.put(v.index(), v.title());
        }

        List<StudioViews.Chapter> siblings = chapters.stream()
                .filter(c -> c.volume() == current.volume())
                .map(StudioController::toRow)
                .toList();

        model.addAttribute("active", "chapters");
        model.addAttribute("pageTitle", current.displayTitle());
        model.addAttribute("novelTitle", meta.title());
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
    public String volumes(Model model) {
        NovelMeta meta = novelMetaLoader.load();
        List<Chapter> chapters;
        try {
            chapters = chapterLoader.loadAll();
        } catch (ContentException e) {
            model.addAttribute("active", "volumes");
            model.addAttribute("pageTitle", "卷结构");
            model.addAttribute("error", e.getMessage());
            model.addAttribute("volumes", List.of());
            model.addAttribute("novelTitle", meta.title());
            return "volumes";
        }

        Map<Integer, String> volumeTitles = new LinkedHashMap<>();
        for (NovelMeta.Volume v : meta.volumes()) {
            volumeTitles.put(v.index(), v.title());
        }
        long totalWords = chapters.stream().mapToLong(Chapter::words).sum();

        model.addAttribute("active", "volumes");
        model.addAttribute("pageTitle", "卷结构");
        model.addAttribute("novelTitle", meta.title());
        model.addAttribute("volumes", groupVolumes(chapters, volumeTitles, totalWords));
        model.addAttribute("totalWordsText", String.format("%,d", totalWords));
        model.addAttribute("chapterCount", chapters.size());
        return "volumes";
    }

    // ---------------------------------------------------------------- 关系图

    @GetMapping("/graph")
    public String graph(Model model) {
        EntityCatalog catalog = entityCatalogLoader.load();
        NovelMeta meta = novelMetaLoader.load();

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
        model.addAttribute("novelTitle", meta.title());
        model.addAttribute("entities", rows);
        model.addAttribute("errors", catalog.errors());
        model.addAttribute("wikiPath", props.contentPath().relativize(props.wikiPath()).toString()
                .replace('\\', '/'));
        return "graph";
    }

    @GetMapping("/graph/{id}")
    public String ego(@PathVariable String id, Model model) {
        EntityCatalog catalog = entityCatalogLoader.load();
        Entity center = catalog.byId().get(id);
        if (center == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "词条不存在: " + id);
        }
        NovelMeta meta = novelMetaLoader.load();
        EgoGraphBuilder.EgoLayout layout = EgoGraphBuilder.build(center, catalog);

        model.addAttribute("active", "graph");
        model.addAttribute("pageTitle", center.title() + " 的关系");
        model.addAttribute("novelTitle", meta.title());
        model.addAttribute("ego", layout);
        model.addAttribute("errors", catalog.errors());
        return "ego";
    }

    // ---------------------------------------------------------------- 工具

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

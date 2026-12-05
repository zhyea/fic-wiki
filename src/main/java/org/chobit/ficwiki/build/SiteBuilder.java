package org.chobit.ficwiki.build;

import org.chobit.ficwiki.config.WikiProperties;
import org.chobit.ficwiki.content.ChapterLoader;
import org.chobit.ficwiki.content.NovelMetaLoader;
import org.chobit.ficwiki.model.Chapter;
import org.chobit.ficwiki.model.Entity;
import org.chobit.ficwiki.model.NovelMeta;
import org.chobit.ficwiki.model.Relation;
import org.chobit.ficwiki.wiki.EntityCatalog;
import org.chobit.ficwiki.wiki.EntityCatalogLoader;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.context.Context;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.spring6.templateresolver.SpringResourceTemplateResolver;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 产物生成：content/ → dist/。纯静态，不依赖任何运行时。
 *
 * <p>产物没有任何 JS：ego 图在构建期算好坐标输出成内联 SVG，交互就是 SVG 里的链接。
 * 这样「打开 index.html 就能看」不是一句口号 —— 断网、离线、file:// 直开都成立。
 *
 * <p>Thymeleaf 在这里不经过 HTTP，用 {@link SpringResourceTemplateResolver} 从 jar 内读
 * {@code classpath:/templates/site/}；css 同样由 Spring 的 ResourceLoader 取。
 * 不用 Thymeleaf 自带的 ClassLoaderTemplateResolver —— 它在 Spring Boot 的嵌套 jar
 * （BOOT-INF/classes）里解析不到资源，实测报 "could not be resolved"。
 */
@Component
public class SiteBuilder {

    /** [[c0001]] 或 [[c0001|第一折]]。 */
    private static final Pattern WIKI_LINK = Pattern.compile("\\[\\[([^\\[\\]|]+)(?:\\|([^\\[\\]]*))?]]");

    private final WikiProperties props;
    private final ChapterLoader chapterLoader;
    private final NovelMetaLoader metaLoader;
    private final EntityCatalogLoader catalogLoader;
    private final ApplicationContext appContext;
    private final SpringTemplateEngine engine;

    public SiteBuilder(WikiProperties props,
                       ChapterLoader chapterLoader,
                       NovelMetaLoader metaLoader,
                       EntityCatalogLoader catalogLoader,
                       ApplicationContext appContext) {
        this.props = props;
        this.chapterLoader = chapterLoader;
        this.metaLoader = metaLoader;
        this.catalogLoader = catalogLoader;
        this.appContext = appContext;

        SpringResourceTemplateResolver resolver = new SpringResourceTemplateResolver();
        resolver.setApplicationContext(appContext);
        resolver.setPrefix("classpath:/templates/site/");
        resolver.setSuffix(".html");
        resolver.setTemplateMode(TemplateMode.HTML);
        resolver.setCharacterEncoding("UTF-8");
        resolver.setCacheable(false);
        this.engine = new SpringTemplateEngine();
        this.engine.setTemplateResolver(resolver);
    }

    /** 一次构建的全部产出计数，供命令打印。 */
    public record Result(int entities, int chapters, int pages, int relations) {
    }

    public Result build() throws IOException {
        List<Chapter> chapters = chapterLoader.loadAll();
        EntityCatalog catalog = catalogLoader.load();
        NovelMeta meta = metaLoader.load();
        Path dist = props.distPath();
        // 相对路径优先：Cloudflare 根目录能用，file:// 直开也能用。
        // 只有显式配了非根 baseUrl（如 /repo/）才切成绝对路径。
        String absBase = absoluteBase(props.baseUrl());

        if (!catalog.errors().isEmpty()) {
            throw new IOException("词条解析失败 " + catalog.errors().size() + " 个，先跑 check: " + catalog.errors().get(0));
        }

        Map<String, Chapter> chapterById = new LinkedHashMap<>();
        for (Chapter c : chapters) {
            chapterById.put(c.id(), c);
        }
        Map<String, Entity> entityById = new LinkedHashMap<>();
        for (Entity e : catalog.entities()) {
            entityById.put(e.id(), e);
        }

        clean(dist);
        int pages = 0;
        final boolean pubChapters = publishedChapters(meta);

        // 首页（与 dist/index.html 同级，前缀为空）
        final String homeBase = prefix(absBase, 0);
        Context index = baseContext(meta, homeBase, "总览");
        index.setVariable("entities", catalog.entities().stream()
                .sorted(Comparator.comparingInt((Entity e) -> -catalog.degree(e.id()))
                        .thenComparing(e -> e.title() == null ? "" : e.title()))
                .map(e -> card(e, homeBase, catalog.degree(e.id())))
                .toList());
        index.setVariable("chapterCount", chapters.size());
        index.setVariable("totalWords", chapters.stream().mapToLong(Chapter::words).sum());
        index.setVariable("publishChapters", publishedChapters(meta));
        write(dist.resolve("index.html"), "index", index);
        pages++;

        // 词条页
        for (Entity e : catalog.entities()) {
            String base = prefix(absBase, 3);
            Context ctx = baseContext(meta, base, e.title());
            ctx.setVariable("entity", e);
            ctx.setVariable("aliasesText", String.join("、", e.aliases()));
            ctx.setVariable("intro", entryBody(linkify(e.body(), base, chapterById, entityById, pubChapters)));
            ctx.setVariable("relations", relationRows(e, catalog, base));
            ctx.setVariable("backlinks", backlinkRows(e, catalog, base));
            ctx.setVariable("ego", EgoSvg.render(e, catalog, base));
            ctx.setVariable("sourceQuotes", e.relations().stream()
                    .filter(r -> r.quote() != null && !r.quote().isBlank())
                    .map(r -> quoteView(r, catalog, chapterById))
                    .toList());
            ctx.setVariable("firstAppearTitle", chapterLabel(chapterById.get(e.firstAppear())));
            ctx.setVariable("firstAppearHref",
                    e.firstAppear() == null || !pubChapters ? "" : base + "chapters/" + e.firstAppear() + "/");
            write(dist.resolve("wiki").resolve(e.type().dirName()).resolve(e.id()).resolve("index.html"), "entity", ctx);
            pages++;
        }

        // 章节页（默认不发：版权与平台 AUP）
        int chapterPages = 0;
        if (publishedChapters(meta)) {
            List<Chapter> ordered = new ArrayList<>(chapters);
            ordered.sort(Comparator.comparingInt(Chapter::order));
            for (int i = 0; i < ordered.size(); i++) {
                Chapter c = ordered.get(i);
                String base = prefix(absBase, 2);
                Context ctx = baseContext(meta, base, c.displayTitle());
                ctx.setVariable("chapter", c);
                ctx.setVariable("paragraphs", paragraphize(linkify(c.body(), base, chapterById, entityById, pubChapters)));
                ctx.setVariable("prev", i > 0 ? ordered.get(i - 1) : null);
                ctx.setVariable("next", i < ordered.size() - 1 ? ordered.get(i + 1) : null);
                ctx.setVariable("base", base);
                // 引用本折的词条
                ctx.setVariable("entities", catalog.entities().stream()
                        .filter(e -> c.id().equals(e.firstAppear())
                                || e.relations().stream().anyMatch(r -> r.sourceRefs().contains(c.id())))
                        .map(e -> card(e, base, catalog.degree(e.id())))
                        .toList());
                write(dist.resolve("chapters").resolve(c.id()).resolve("index.html"), "chapter", ctx);
                chapterPages++;
            }
        }

        // 样式
        // 样式也从 jar 内取，不读工作目录；缺了就报错，别静默产出无样式页面
        Resource cssResource = appContext.getResource("classpath:/static/css/site.css");
        if (!cssResource.exists()) {
            throw new IOException("classpath 缺少 /static/css/site.css");
        }
        try (InputStream css = cssResource.getInputStream()) {
            Files.createDirectories(dist.resolve("assets"));
            Files.copy(css, dist.resolve("assets").resolve("site.css"), StandardCopyOption.REPLACE_EXISTING);
        }
        Files.writeString(dist.resolve(".nojekyll"), "", StandardCharsets.UTF_8);

        int relations = catalog.entities().stream().mapToInt(e -> e.relations().size()).sum();
        return new Result(catalog.entities().size(), chapterPages, pages + chapterPages, relations);
    }

    // ---------------------------------------------------------------- 视图模型

    record Card(String id, String title, String href, List<String> kinds, int degree, boolean draft,
                String firstAppear) {
    }

    record RelationRow(String name, String id, String href, String kind, String quote, List<String> chapters) {
    }

    record QuoteView(String target, String kind, String quote, List<String> chapters) {
    }

    private Card card(Entity e, String base, int degree) {
        Set<String> kinds = new LinkedHashSet<>();
        e.relations().forEach(r -> kinds.add(r.kind()));
        return new Card(e.id(), e.title(), base + "wiki/" + e.type().dirName() + "/" + e.id() + "/",
                new ArrayList<>(kinds), degree, !e.published(), e.firstAppear());
    }

    private List<RelationRow> relationRows(Entity e, EntityCatalog catalog, String base) {
        List<RelationRow> rows = new ArrayList<>();
        for (Relation r : e.relations()) {
            Entity target = catalog.byId().get(r.target());
            rows.add(new RelationRow(displayName(target, r.target()),
                    r.target(), hrefOf(target, r.target(), base), r.kind(), r.quote(), r.sourceRefs()));
        }
        return rows;
    }

    private static String displayName(Entity e, String fallback) {
        return e == null || e.title() == null || e.title().isBlank() ? fallback : e.title();
    }

    private static String hrefOf(Entity e, String fallbackId, String base) {
        return e == null ? "" : base + "wiki/" + e.type().dirName() + "/" + e.id() + "/";
    }

    private List<RelationRow> backlinkRows(Entity e, EntityCatalog catalog, String base) {
        List<RelationRow> rows = new ArrayList<>();
        for (Entity other : catalog.entities()) {
            if (other.id().equals(e.id())) {
                continue;
            }
            for (Relation r : other.relations()) {
                if (e.id().equals(r.target())) {
                    rows.add(new RelationRow(other.title(), other.id(),
                            base + "wiki/" + other.type().dirName() + "/" + other.id() + "/",
                            r.kind(), r.quote(), r.sourceRefs()));
                }
            }
        }
        return rows;
    }

    private QuoteView quoteView(Relation r, EntityCatalog catalog, Map<String, Chapter> chapterById) {
        Entity target = catalog.byId().get(r.target());
        String name = target == null ? r.target() : (target.title() == null ? r.target() : target.title());
        List<String> labels = new ArrayList<>();
        for (String ref : r.sourceRefs()) {
            labels.add(chapterLabel(chapterById.get(ref)));
        }
        return new QuoteView(name, r.kind(), r.quote(), labels);
    }

    private static String chapterLabel(Chapter c) {
        if (c == null) {
            return "";
        }
        String t = c.displayTitle();
        return t.isBlank() ? c.id() : t;
    }

    // ---------------------------------------------------------------- 渲染辅助

    private Context baseContext(NovelMeta meta, String base, String pageTitle) {
        Context ctx = new Context(Locale.SIMPLIFIED_CHINESE);
        ctx.setVariable("novelTitle", meta == null || meta.title() == null ? "小说 wiki" : meta.title());
        ctx.setVariable("author", meta == null || meta.author() == null ? "" : meta.author());
        ctx.setVariable("pageTitle", pageTitle);
        ctx.setVariable("base", base);
        return ctx;
    }

    private void write(Path file, String template, Context ctx) throws IOException {
        Files.createDirectories(file.getParent());
        String html = engine.process(template, ctx);
        Files.writeString(file, html, StandardCharsets.UTF_8);
    }

    private static void clean(Path dist) throws IOException {
        if (!Files.isDirectory(dist)) {
            Files.createDirectories(dist);
            return;
        }
        try (var stream = Files.walk(dist)) {
            List<Path> paths = stream.sorted(Comparator.reverseOrder()).toList();
            for (Path p : paths) {
                if (!p.equals(dist)) {
                    Files.deleteIfExists(p);
                }
            }
        }
    }

    private boolean publishedChapters(NovelMeta meta) {
        if (meta != null && meta.publishChapters() != null) {
            return meta.publishChapters();
        }
        return props.publishChapters();
    }

    /** 相对/绝对两态：null 表示用相对路径；非 null 是补全斜杠后的绝对前缀。 */
    static String absoluteBase(String baseUrl) {
        String b = baseUrl == null ? "" : baseUrl.trim();
        if (b.isEmpty() || "/".equals(b) || ".".equals(b)) {
            return null;
        }
        if (!b.startsWith("/")) {
            b = "/" + b;
        }
        return b.endsWith("/") ? b : b + "/";
    }

    /** 相对模式下按输出层级退够层数；绝对模式下直接用 base。 */
    static String prefix(String absBase, int depth) {
        if (absBase != null) {
            return absBase;
        }
        return "../".repeat(Math.max(0, depth));
    }

    /** [[c0001]] → 链接；找不到目标就原样留文字，并加上标记（check 会另报死链）。 */
    String linkify(String body, String base, Map<String, Chapter> chapterById,
                   Map<String, Entity> entityById, boolean publishChapters) {
        if (body == null || body.isEmpty()) {
            return "";
        }
        Matcher m = WIKI_LINK.matcher(body);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String id = m.group(1).strip();
            String label = m.group(2) == null || m.group(2).isBlank() ? null : m.group(2).strip();
            String href = null;
            String text = label;
            Entity target = entityById.get(id);
            if (target != null) {
                href = base + "wiki/" + target.type().dirName() + "/" + id + "/";
                if (text == null) {
                    text = displayName(target, id);
                }
            } else if (chapterById.containsKey(id)) {
                // 不发布正文时，章节不是可点目标 —— 指向不存在的页面比不给链接更糟
                href = publishChapters ? base + "chapters/" + id + "/" : null;
                if (text == null) {
                    text = chapterLabel(chapterById.get(id));
                }
            }
            String repl = href != null
                    ? "<a href=\"" + href + "\">" + esc(text) + "</a>"
                    : "<span class=\"ch\">" + esc(text == null ? id : text) + "</span>";
            m.appendReplacement(sb, Matcher.quoteReplacement(repl));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /**
     * 词条正文只有 merge 写的那套固定格式：{@code ## 出处} + 引文 + 章次 + 尾注。
     * 面板标题已经写了「出处」，所以标题行丢掉；引文成 blockquote；_斜体_ 转 em。
     */
    static String entryBody(String html) {
        if (html == null || html.isBlank()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (String block : html.split("\n\\s*\n")) {
            String t = block.strip();
            // 纯斜体的尾注是给维护者看的工作状态，不进产物
            if (t.isEmpty() || t.startsWith("## ") || (t.startsWith("_") && t.endsWith("_"))) {
                continue;
            }
            String inline = t.replaceAll("_([^_]+)_", "<em>$1</em>").replace("\n", " ");
            if (t.startsWith("> ")) {
                sb.append("<blockquote>").append(inline.substring(2).strip()).append("</blockquote>");
            } else {
                sb.append("<p>").append(inline).append("</p>");
            }
        }
        return sb.toString();
    }

    /** 正文按空行切段；段内已是 HTML（链接），所以模板用 utext。 */
    static List<String> paragraphize(String html) {
        List<String> out = new ArrayList<>();
        if (html == null || html.isBlank()) {
            return out;
        }
        for (String p : html.split("\n\\s*\n")) {
            String t = p.strip();
            if (!t.isEmpty()) {
                out.add(t.replace("\n", " "));
            }
        }
        return out;
    }

    static String esc(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}

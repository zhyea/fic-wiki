package org.chobit.ficwiki.command;

import org.chobit.ficwiki.ai.LocalResultStore;
import org.chobit.ficwiki.book.BookEnv;
import org.chobit.ficwiki.book.BookException;
import org.chobit.ficwiki.book.BookResolver;
import org.chobit.ficwiki.cli.WikiExitCode;
import org.chobit.ficwiki.content.ChapterLoader;
import org.chobit.ficwiki.model.Chapter;
import org.chobit.ficwiki.wiki.EntryDraftBuilder;
import org.chobit.ficwiki.workbench.MemoryRepository;
import org.chobit.ficwiki.workbench.MemoryStoreFactory;
import org.chobit.ficwiki.workbench.WorkbenchMemory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * merge：抽取结果 + 人工判定 → content/books/<code>/wiki/characters/*.md 词条。
 *
 * <pre>
 * --min-chapters=2   出现章数门槛；人工标了 keep 的可以越线
 * --force            覆盖已存在的词条（覆盖前备份到 <code>/_review/merge-backup/）
 * --dry-run          只报告、不写盘
 * </pre>
 *
 * <p><b>为什么不默认覆盖</b>：词条正文是人工会往里写东西的地方。默认只补新词条，
 * 已有的一律跳过；真要重写用 --force，并且先备份。数据不丢失优先于省事。
 *
 * <p><b>断链检查</b>：关系两端都必须有成型的词条，否则跳过计数 —— 写向不存在的 id
 * 就是悬空双链，check 阶段会报 ERROR。
 */
@Component
public class MergeCommand {

    private final ChapterLoader chapterLoader;
    private final LocalResultStore resultStore;
    private final BookResolver resolver;
    private final MemoryStoreFactory memoryStores;

    public MergeCommand(ChapterLoader chapterLoader,
                        LocalResultStore resultStore,
                        BookResolver resolver,
                        MemoryStoreFactory memoryStores) {
        this.chapterLoader = chapterLoader;
        this.resultStore = resultStore;
        this.resolver = resolver;
        this.memoryStores = memoryStores;
    }

    public int run(ApplicationArguments args) {
        BookEnv book;
        try {
            book = resolver.forArgs(args);
        } catch (BookException e) {
            System.out.println("[ERROR] " + e.getMessage());
            return WikiExitCode.USAGE_ERROR;
        }
        // 门槛的默认值跟着书走（book.yml 的 build.min-chapters），命令行可临时覆盖
        int minChapters = intOption(args, "min-chapters", book.build().minChapters());
        boolean force = args.containsOption("force");
        boolean dryRun = args.containsOption("dry-run");

        List<Chapter> chapters;
        try {
            chapters = chapterLoader.loadAll(book.paths());
        } catch (RuntimeException e) {
            System.out.println("[ERROR] 读取章节失败: " + e.getMessage());
            return WikiExitCode.VALIDATION_FAILED;
        }
        if (chapters.isEmpty()) {
            System.out.println("[ERROR] 没有章节，先跑 import");
            return WikiExitCode.USAGE_ERROR;
        }

        List<LocalResultStore.StoredExtraction> extractions = resultStore.loadAll(book.paths());
        if (extractions.isEmpty()) {
            System.out.println("[ERROR] 没有抽取结果，先跑 extract");
            return WikiExitCode.USAGE_ERROR;
        }

        MemoryRepository memoryStore = memoryStores.forBook(book);

        // 记忆库不可用就停下：load() 会退化成空记忆，人工的 drop / reject 会被静默忽略，
        // 合并出来的词条就是错的。宁可失败，也不产出「看着成功但判定丢了」的内容。
        if (!memoryStore.available()) {
            System.out.println("[ERROR] 记忆存储不可用: " + memoryStore.describe()
                    + " → " + memoryStore.healthMessage());
            System.out.println("        先把数据库起起来；或临时加 --wiki.memory.mode=file 读书目录下的 memory.yml");
            return WikiExitCode.VALIDATION_FAILED;
        }

        WorkbenchMemory memory = memoryStore.load();
        Path wikiDir = book.paths().wiki().resolve("characters");
        Map<String, String> existingByTitle = existingTitles(wikiDir);

        EntryDraftBuilder.Result result = EntryDraftBuilder.build(
                chapters, extractions, memory, existingByTitle, minChapters);

        System.out.printf("书籍: %s（%s）%n", book.title(), book.code());
        System.out.printf("输入: %d 章 / %d 份抽取 / 判定 %d 人 + %d 关系  门槛: %d 章%s%n",
                chapters.size(), extractions.size(),
                memory.getPeople().size(), memory.getRelations().size(),
                minChapters, dryRun ? "  [DRY-RUN]" : "");
        System.out.printf("记忆: %s%n", memoryStore.describe());

        int created = 0;
        int kept = 0;
        int failed = 0;
        List<String> written = new ArrayList<>();

        for (EntryDraftBuilder.EntryDraft draft : result.drafts()) {
            Path file = wikiDir.resolve(draft.id() + ".md");
            boolean exists = Files.isRegularFile(file);
            if (exists && !force) {
                kept++;
                continue;
            }
            if (dryRun) {
                created++;
                written.add(draft.id() + (exists ? "（将覆盖）" : ""));
                continue;
            }
            try {
                if (exists) {
                    backup(book, file, draft.id());
                }
                Files.createDirectories(wikiDir);
                Files.writeString(file, render(draft), StandardCharsets.UTF_8);
                created++;
                written.add(draft.id());
            } catch (IOException e) {
                failed++;
                System.out.printf("  %-28s 写入失败: %s%n", draft.id(), e.getMessage());
            }
        }

        Map<EntryDraftBuilder.RelationSkip, Integer> skips = result.relationSkips();
        int relationsWritten = result.drafts().stream().mapToInt(d -> d.relations().size()).sum();

        if (!written.isEmpty()) {
            System.out.println("产出词条:");
            for (String id : written) {
                System.out.println("  " + id);
            }
        }
        System.out.printf("%n词条: %s %d 份，跳过（已存在）%d 份，失败 %d 份%n",
                dryRun ? "将写入" : "新建", created, kept, failed);
        System.out.printf("关系: 写入 %d 条；跳过 已否决 %d / 端点被忽略 %d / 端点无词条 %d%n",
                relationsWritten,
                skips.getOrDefault(EntryDraftBuilder.RelationSkip.REJECTED, 0),
                skips.getOrDefault(EntryDraftBuilder.RelationSkip.DROPPED, 0),
                skips.getOrDefault(EntryDraftBuilder.RelationSkip.TARGET_MISSING, 0));
        if (!result.belowThreshold().isEmpty()) {
            System.out.printf("未达标（不足 %d 章，不会建词条）%d 个: %s%n",
                    minChapters, result.belowThreshold().size(),
                    String.join("、", result.belowThreshold()));
        }
        System.out.printf("词条目录: %s%n", wikiDir);

        return failed > 0 ? WikiExitCode.RENDER_FAILED : WikiExitCode.OK;
    }

    // ---------------------------------------------------------------- 渲染

    static String render(EntryDraftBuilder.EntryDraft draft) {
        StringBuilder sb = new StringBuilder();
        sb.append("---\n");
        sb.append("id: ").append(draft.id()).append('\n');
        sb.append("type: character\n");
        sb.append("title: ").append(quote(draft.title())).append('\n');
        sb.append("aliases: ").append(inlineList(draft.aliases())).append('\n');
        sb.append("tags: []\n");
        sb.append("status: draft\n");
        sb.append("spoilerLevel: 0\n");
        if (draft.firstAppear() != null && !draft.firstAppear().isBlank()) {
            sb.append("firstAppear: ").append(draft.firstAppear()).append('\n');
        }
        if (!draft.relations().isEmpty()) {
            sb.append("relations:\n");
            for (EntryDraftBuilder.DraftRelation r : draft.relations()) {
                sb.append("  - target: ").append(r.target()).append('\n');
                sb.append("    kind: ").append(quote(r.kind())).append('\n');
                sb.append("    sourceRefs: ").append(inlineList(r.sourceRefs())).append('\n');
                sb.append("    quote: ").append(quote(r.quote())).append('\n');
            }
        }
        sb.append("ai:\n");
        sb.append("  model: ").append(quote(draft.model())).append('\n');
        sb.append("  modelDigest: ").append(quote(draft.modelDigest())).append('\n');
        sb.append("  generatedAt: ").append(quote(OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString())).append('\n');
        sb.append("  reviewed: ").append(draft.reviewed()).append('\n');
        sb.append("---\n\n");

        sb.append("## 出处\n\n");
        if (draft.introQuote() != null && !draft.introQuote().isBlank()) {
            sb.append("> ").append(draft.introQuote()).append("\n\n");
        }
        String first = draft.firstAppear();
        if (first != null && !first.isBlank()) {
            sb.append("首次出现于 [[").append(first).append("]]；");
        }
        sb.append("共 ").append(draft.chapterCount()).append(" 章：");
        List<String> refs = draft.chapterIds().stream().map(id -> "[[" + id + "]]").toList();
        sb.append(String.join("、", refs)).append("。\n\n");
        sb.append("_正文待撰写；此处只保留可核对的出处，不做推断。_\n");
        return sb.toString();
    }

    static String quote(String raw) {
        String v = raw == null ? "" : raw;
        return '"' + v.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
    }

    static String inlineList(List<String> values) {
        if (values == null || values.isEmpty()) {
            return "[]";
        }
        List<String> quoted = values.stream().map(MergeCommand::quote).toList();
        return "[" + String.join(", ", quoted) + "]";
    }

    // ---------------------------------------------------------------- 工具

    /** 已有词条的 title → id，保证多次 merge 后 id 稳定（URL 不变）。 */
    private Map<String, String> existingTitles(Path wikiDir) {
        Map<String, String> out = new LinkedHashMap<>();
        if (!Files.isDirectory(wikiDir)) {
            return out;
        }
        try (var stream = Files.list(wikiDir)) {
            for (Path f : stream.filter(p -> p.getFileName().toString().endsWith(".md")).toList()) {
                String text = Files.readString(f, StandardCharsets.UTF_8);
                String id = frontMatterValue(text, "id");
                String title = frontMatterValue(text, "title");
                if (id != null && title != null) {
                    out.put(title, id);
                }
            }
        } catch (IOException e) {
            // 读不到已有词条不影响本次合并，只是 id 可能重新分配
        }
        return out;
    }

    private static String frontMatterValue(String text, String key) {
        if (!text.startsWith("---")) {
            return null;
        }
        int end = text.indexOf("\n---", 3);
        String block = end > 0 ? text.substring(3, end) : text.substring(3);
        for (String line : block.split("\n")) {
            String t = line.strip();
            if (t.startsWith(key + ":")) {
                String v = t.substring(key.length() + 1).strip();
                if (v.startsWith("\"") && v.endsWith("\"") && v.length() >= 2) {
                    v = v.substring(1, v.length() - 1).replace("\\\"", "\"");
                }
                return v;
            }
        }
        return null;
    }

    private void backup(BookEnv book, Path file, String id) throws IOException {
        Path dir = book.paths().review().resolve("merge-backup");
        Files.createDirectories(dir);
        Files.copy(file, dir.resolve(id + ".md"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    private static int intOption(ApplicationArguments args, String name, int fallback) {
        if (!args.containsOption(name)) {
            return fallback;
        }
        List<String> values = args.getOptionValues(name);
        if (values == null || values.isEmpty()) {
            return fallback;
        }
        try {
            return Integer.parseInt(values.get(0).trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}

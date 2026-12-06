package org.chobit.ficwiki.command;

import org.chobit.ficwiki.ai.EntityExtractor;
import org.chobit.ficwiki.ai.LocalResultStore;
import org.chobit.ficwiki.ai.OllamaClient;
import org.chobit.ficwiki.book.BookEnv;
import org.chobit.ficwiki.book.BookException;
import org.chobit.ficwiki.book.BookResolver;
import org.chobit.ficwiki.cli.WikiExitCode;
import org.chobit.ficwiki.content.ChapterLoader;
import org.chobit.ficwiki.model.Chapter;
import org.chobit.ficwiki.settings.ModelSettings;
import org.chobit.ficwiki.settings.StudioSettingsStore;
import org.springframework.boot.ApplicationArguments;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * extract：章节正文 → {@code content/books/<code>/_ai/local/{id}.json}。
 *
 * <pre>
 * --chapter=c0001        只跑一章
 * --volume=1             只跑某卷
 * --limit=10             只跑前 N 章
 * --chunk=1800           覆盖设置页的分块字数
 * --model=gpt-oss:20b    覆盖设置页的模型
 * --force                忽略已有结果重跑
 * </pre>
 *
 * <p>参数默认全部来自设置页（{@code studio.yml} 覆盖层，缺项回落到 {@code application.yml}），
 * 命令行只做临时覆盖 —— 这样「界面改完即生效」不是一句空话。
 *
 * <p>断点续跑：结果文件存在且模型一致即跳过，中断后重跑从断点继续。
 */
@Component
public class ExtractCommand {

    private final ChapterLoader chapterLoader;
    private final EntityExtractor extractor;
    private final LocalResultStore store;
    private final OllamaClient ollama;
    private final StudioSettingsStore settingsStore;
    private final BookResolver resolver;

    public ExtractCommand(ChapterLoader chapterLoader,
                          EntityExtractor extractor,
                          LocalResultStore store,
                          OllamaClient ollama,
                          StudioSettingsStore settingsStore,
                          BookResolver resolver) {
        this.chapterLoader = chapterLoader;
        this.extractor = extractor;
        this.store = store;
        this.ollama = ollama;
        this.settingsStore = settingsStore;
        this.resolver = resolver;
    }

    public int run(ApplicationArguments args) {
        return run(args, System.out);
    }

    /**
     * 同上，但把进度写到调用方给的流里 —— studio 的流水线页用它把日志收进任务面板，
     * 而不是让输出跑到服务端控制台上（那样页面上什么都看不见）。
     */
    public int run(ApplicationArguments args, PrintStream out) {
        BookEnv book;
        try {
            book = resolver.forArgs(args);
        } catch (BookException e) {
            out.println("[ERROR] " + e.getMessage());
            return WikiExitCode.USAGE_ERROR;
        }
        ModelSettings settings = settingsStore.load();
        String baseUrl = settings.getBaseUrl();
        String model = option(args, "model", settings.getModel());
        int chunk = intOption(args, "chunk", settings.getChunkChars());
        boolean force = args.containsOption("force");

        EntityExtractor.RunConfig cfg = new EntityExtractor.RunConfig(
                baseUrl, model, settings.getNumCtx(), settings.getTemperature(),
                settings.getNumPredict(), settings.getKeepAlive(),
                settings.getTimeoutSeconds(), chunk);

        OllamaClient.TagsResult tags = ollama.listModels(baseUrl);
        if (!tags.ok()) {
            out.println("[ERROR] Ollama 不可用: " + tags.error());
            return WikiExitCode.RENDER_FAILED;
        }
        boolean modelInstalled = tags.models().stream().anyMatch(m -> m.name().equals(model));
        if (!modelInstalled) {
            out.println("[ERROR] 模型未安装: " + model);
            out.println("        已安装: " + tags.models().stream().map(OllamaClient.InstalledModel::name).toList());
            return WikiExitCode.USAGE_ERROR;
        }
        String digest = tags.models().stream()
                .filter(m -> m.name().equals(model))
                .map(OllamaClient.InstalledModel::digest)
                .findFirst().orElse("");

        List<Chapter> targets;
        try {
            targets = select(chapterLoader.loadAll(book.paths()), args);
        } catch (RuntimeException e) {
            out.println("[ERROR] 读取章节失败: " + e.getMessage());
            return WikiExitCode.VALIDATION_FAILED;
        }
        if (targets.isEmpty()) {
            out.println("[ERROR] 没有匹配的章节");
            return WikiExitCode.USAGE_ERROR;
        }

        out.printf("书籍: %s（%s）%n", book.title(), book.code());
        out.printf("模型: %s (%s)  分块: %d 字  num_ctx: %d  num_predict: %d  目标: %d 章%n",
                model, digest.isEmpty() ? "无 digest" : digest.substring(0, Math.min(12, digest.length())),
                chunk, settings.getNumCtx(), cfg.budget(), targets.size());
        out.printf("配置来源: %s%n", settingsStore.exists()
                ? settingsStore.file().toString() + "（studio 设置页）"
                : "application.yml 默认值");

        int done = 0;
        int skipped = 0;
        int failed = 0;
        int totalChars = 0;
        int totalRelations = 0;
        int totalDropped = 0;
        long started = System.currentTimeMillis();

        for (Chapter chapter : targets) {
            if (!force && store.isDone(book.paths(), chapter.id(), model)) {
                skipped++;
                continue;
            }
            long t0 = System.currentTimeMillis();
            EntityExtractor.Extraction extraction = extractor.extract(chapter, cfg);

            boolean anyBlockOk = extraction.blocks().stream().anyMatch(EntityExtractor.BlockStat::ok);
            boolean networkDown = extraction.blocks().stream()
                    .anyMatch(b -> b.error() != null && b.error().contains("连不上"));

            if (networkDown) {
                out.println("[ERROR] Ollama 连接中断，已中止。已完成的结果已落盘，重跑会从断点继续。");
                return WikiExitCode.RENDER_FAILED;
            }
            if (!anyBlockOk) {
                failed++;
                out.printf("  %-8s 失败  %s%n", chapter.id(),
                        extraction.blocks().isEmpty() ? "无分块" : extraction.blocks().get(0).error());
                continue;
            }

            try {
                store.save(book.paths(), extraction, digest);
            } catch (IOException e) {
                out.println("[ERROR] 写入失败 " + chapter.id() + ": " + e.getMessage());
                return WikiExitCode.RENDER_FAILED;
            }

            done++;
            totalChars += chapter.body().length();
            totalRelations += extraction.relations().size();
            totalDropped += extraction.rejected();

            long sec = (System.currentTimeMillis() - t0) / 1000;
            out.printf("  %-8s %s  %d字  %d块  %d人 %d关系  剔除无据 %d  %ds%n",
                    chapter.id(),
                    chapter.label() == null ? "" : chapter.label(),
                    chapter.body().length(),
                    extraction.blocks().size(),
                    extraction.characters().size(),
                    extraction.relations().size(),
                    extraction.rejected(),
                    Math.max(sec, 1));
        }

        long total = (System.currentTimeMillis() - started) / 1000;
        out.printf("%n完成: 新抽取 %d 章，跳过 %d 章，失败 %d 章%n", done, skipped, failed);
        out.printf("产出: %d 字正文，%d 条关系，丢弃无出处条目 %d%n", totalChars, totalRelations, totalDropped);
        out.printf("耗时: %d 分 %d 秒%n", total / 60, total % 60);
        out.printf("结果目录: %s%n", store.localDir(book.paths()));

        return failed > 0 && done == 0 ? WikiExitCode.VALIDATION_FAILED : WikiExitCode.OK;
    }

    private List<Chapter> select(List<Chapter> all, ApplicationArguments args) {
        List<Chapter> sorted = new ArrayList<>(all);
        sorted.sort(Comparator.comparingInt(Chapter::order));

        String chapterId = option(args, "chapter", null);
        if (chapterId != null) {
            return sorted.stream().filter(c -> c.id().equals(chapterId)).toList();
        }

        String volume = option(args, "volume", null);
        if (volume != null) {
            int v = Integer.parseInt(volume);
            return sorted.stream().filter(c -> c.volume() != null && c.volume() == v).toList();
        }

        String limit = option(args, "limit", null);
        if (limit != null) {
            int n = Math.max(1, Integer.parseInt(limit));
            return sorted.size() <= n ? sorted : sorted.subList(0, n);
        }
        return sorted;
    }

    private static String option(ApplicationArguments args, String name, String fallback) {
        if (!args.containsOption(name)) {
            return fallback;
        }
        List<String> values = args.getOptionValues(name);
        if (values == null || values.isEmpty()) {
            return fallback;
        }
        String v = values.get(0);
        return v == null || v.isBlank() ? fallback : v.trim();
    }

    private static int intOption(ApplicationArguments args, String name, int fallback) {
        String v = option(args, name, null);
        if (v == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(v);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}

package org.chobit.ficwiki.command;

import org.chobit.ficwiki.book.BookCatalog;
import org.chobit.ficwiki.book.BookEnv;
import org.chobit.ficwiki.book.BookException;
import org.chobit.ficwiki.book.BookMeta;
import org.chobit.ficwiki.book.BookMetaLoader;
import org.chobit.ficwiki.book.BookRef;
import org.chobit.ficwiki.book.BookResolver;
import org.chobit.ficwiki.book.BookService;
import org.chobit.ficwiki.cli.WikiExitCode;
import org.chobit.ficwiki.content.ChapterSplitter;
import org.chobit.ficwiki.util.EncodingDetector;
import org.chobit.ficwiki.util.Hashes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * import：txt → {@code content/books/<code>/chapters/cNNNN.md}。
 *
 * <pre>
 * --source=D:/zhy/x.txt   必填
 * --book=yedaoji          指定书；不存在时按 --title 建一本
 * --title=妖刀记          新书书名；缺省用 txt 文件名
 * --author=默默猴         新书作者；缺省空
 * </pre>
 *
 * <p>只做无损清洗（去广告行/去卷完标记/压缩空行），不修错字 ——
 * quote 字面校验依赖原文一致性（方案 §7.0）。
 */
@Component
public class ImportCommand {

    private static final Logger log = LoggerFactory.getLogger(ImportCommand.class);

    private final BookCatalog catalog;
    private final BookService bookService;
    private final BookMetaLoader metaLoader;
    private final BookResolver resolver;

    public ImportCommand(BookCatalog catalog, BookService bookService,
                         BookMetaLoader metaLoader, BookResolver resolver) {
        this.catalog = catalog;
        this.bookService = bookService;
        this.metaLoader = metaLoader;
        this.resolver = resolver;
    }

    public int run(ApplicationArguments args) {
        if (!args.containsOption("source")) {
            log.error("缺少 --source 参数，例：--source=D:/zhy/妖刀记.txt（用正斜杠）");
            return WikiExitCode.USAGE_ERROR;
        }

        Path source = Path.of(args.getOptionValues("source").get(0));
        if (!Files.isRegularFile(source)) {
            log.error("源文件不存在: {}", source);
            return WikiExitCode.USAGE_ERROR;
        }

        boolean force = args.containsOption("force");

        try {
            BookEnv book = resolveOrCreate(args, source);
            Charset charset = EncodingDetector.detect(source);
            log.info("书: {}（{}）  编码: {}", book.code(), book.title(), charset.name());

            String text = Files.readString(source, charset);
            log.info("读取完成: {} 字符", text.length());

            ChapterSplitter.Result result = ChapterSplitter.split(text);
            List<ChapterSplitter.RawChapter> chapters = result.chapters();

            log.info("识别折数: {}", chapters.size());
            log.info("剔除卷首简介 {} 行、广告行 {} 行，舍弃前言 {} 行",
                    result.droppedIntroLines(), result.droppedAdLines(), result.droppedLeadingLines());

            Files.createDirectories(book.paths().chapters());

            int written = 0;
            int skipped = 0;
            long totalWords = 0;

            for (int i = 0; i < chapters.size(); i++) {
                ChapterSplitter.RawChapter ch = chapters.get(i);
                String id = String.format("c%04d", i + 1);
                Path target = book.paths().chapters().resolve(id + ".md");
                totalWords += ch.wordCount();

                if (Files.exists(target) && !force) {
                    skipped++;
                    continue;
                }
                Files.writeString(target, render(id, i + 1, ch), StandardCharsets.UTF_8);
                written++;
            }

            rememberSource(book, source);

            log.info("写入 {} 个文件，跳过 {} 个已存在文件（--force 可覆盖）", written, skipped);
            log.info("总字数: {}", totalWords);
            return WikiExitCode.OK;

        } catch (BookException e) {
            log.error("{}", e.getMessage());
            return WikiExitCode.USAGE_ERROR;
        } catch (IOException e) {
            log.error("导入失败: {}", e.getMessage(), e);
            return WikiExitCode.RENDER_FAILED;
        } catch (RuntimeException e) {
            log.error("导入失败: {}", e.getMessage());
            return WikiExitCode.VALIDATION_FAILED;
        }
    }

    /** 指定了 --book 但不存在时，按 --title 或 txt 文件名建书；没指定则走默认书规则。 */
    private BookEnv resolveOrCreate(ApplicationArguments args, Path source) throws IOException {
        String code = args.containsOption(BookResolver.PARAM)
                ? args.getOptionValues(BookResolver.PARAM).get(0) : null;
        if (code != null && !code.isBlank() && catalog.find(BookService.normalize(code)).isEmpty()) {
            String title = args.containsOption("title")
                    ? args.getOptionValues("title").get(0) : baseName(source);
            String author = args.containsOption("author")
                    ? args.getOptionValues("author").get(0) : "";
            BookRef created = bookService.create(code, title, author);
            log.info("新建书籍: {}（{}）", created.code(), created.title());
        }
        return resolver.forArgs(args);
    }

    /** 把 txt 路径记进 book.yml，下次重导不用翻命令行历史。 */
    private void rememberSource(BookEnv book, Path source) throws IOException {
        BookMeta meta = book.meta();
        BookMeta updated = new BookMeta(meta.code(), meta.title(), meta.author(), meta.summary(),
                meta.status(), source.toAbsolutePath().toString().replace('\\', '/'),
                meta.volumes(), meta.build());
        metaLoader.save(book.paths(), updated);
    }

    private static String baseName(Path source) {
        String name = source.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private String render(String id, int order, ChapterSplitter.RawChapter ch) {
        StringBuilder sb = new StringBuilder(4096);
        sb.append("---\n");
        sb.append("id: ").append(id).append('\n');
        sb.append("label: ").append(quote(ch.label())).append('\n');
        sb.append("title: ").append(quote(ch.title())).append('\n');
        sb.append("volume: ").append(ch.volume()).append('\n');
        sb.append("order: ").append(order).append('\n');
        sb.append("words: ").append(ch.wordCount()).append('\n');
        sb.append("sourceHash: ").append(quote(Hashes.sha256(ch.body()))).append('\n');
        sb.append("---\n\n");
        sb.append(ch.body()).append('\n');
        return sb.toString();
    }

    private static String quote(String value) {
        String v = value == null ? "" : value;
        return "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}

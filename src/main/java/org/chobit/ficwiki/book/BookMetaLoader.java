package org.chobit.ficwiki.book;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import org.chobit.ficwiki.config.WikiProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * {@code book.yml} 的读写。
 *
 * <p>写盘手拼 YAML（不用 Jackson 序列化）是为了保住文件头注释与固定字段顺序 ——
 * 这本书的配置是要人工看、要进 git diff 的。
 *
 * <p>读：YAML 里的键是 kebab-case（{@code base-url}），record 里是驼峰，所以显式配
 * {@link PropertyNamingStrategies#KEBAB_CASE}；缺了它就是「整份文件解析失败、静默回落默认值」，
 * 页面上只会看到书名变成 code 这种怪现象，很难反推到这里（实测踩过）。
 *
 * <p>读失败不崩，但**不假装没事**：{@link Loaded#error()} 带回原因，页面与命令都显式报出来。
 */
@Component
public class BookMetaLoader {

    private static final Logger log = LoggerFactory.getLogger(BookMetaLoader.class);

    private final WikiProperties props;
    private final ObjectMapper yaml = new ObjectMapper(new YAMLFactory());

    public BookMetaLoader(WikiProperties props) {
        this.props = props;
        this.yaml.setPropertyNamingStrategy(PropertyNamingStrategies.KEBAB_CASE);
    }

    /** 解析结果：元信息 + 解析失败原因（成功时为 {@code null}）。 */
    public record Loaded(BookMeta meta, String error) {
    }

    public Loaded load(BookPaths paths) {
        Path file = paths.bookFile();
        if (!Files.isRegularFile(file)) {
            return new Loaded(defaults(paths.code()), null);
        }
        try {
            BookMeta meta = yaml.readValue(file.toFile(), BookMeta.class);
            if (meta == null) {
                return new Loaded(defaults(paths.code()), null);
            }
            return new Loaded(new BookMeta(
                    notBlank(meta.code()) ? meta.code().strip() : paths.code(),
                    notBlank(meta.title()) ? meta.title() : paths.code(),
                    meta.author() == null ? "" : meta.author(),
                    meta.summary() == null ? "" : meta.summary(),
                    notBlank(meta.status()) ? meta.status() : "draft",
                    meta.source() == null ? "" : meta.source(),
                    meta.volumes(), meta.build()), null);
        } catch (IOException e) {
            String message = oneLine(e.getMessage());
            log.warn("{} 解析失败，按默认值处理: {}", file, message);
            return new Loaded(defaults(paths.code()),
                    "book.yml 解析失败（正在用默认值）: " + message);
        }
    }

    /** 只要元信息、不关心解析错误时的便捷取法（书单列表用）。 */
    public BookMeta meta(BookPaths paths) {
        return load(paths).meta();
    }

    public BookMeta defaults(String code) {
        return new BookMeta(code, code, "", "", "draft", "", List.of(), null);
    }

    /** 该书生效的生成配置：book.yml 里写了就用，没写落回 application.yml 的全局默认。 */
    public Build resolvedBuild(BookMeta meta) {
        BookMeta.Build b = meta.build();
        return new Build(
                b != null && notBlank(b.baseUrl()) ? b.baseUrl().strip() : props.baseUrl(),
                b != null && b.publishChapters() != null ? b.publishChapters() : props.publishChapters(),
                b != null && b.strict() != null ? b.strict() : props.strict(),
                b != null && b.minChapters() != null ? b.minChapters() : props.minChapters());
    }

    /** 生效配置的扁平载体，模板与构建直接用，不再到处三元判断。 */
    public record Build(String baseUrl, boolean publishChapters, boolean strict, int minChapters) {
    }

    public void save(BookPaths paths, BookMeta meta) throws IOException {
        Path file = paths.bookFile();
        Files.createDirectories(file.getParent());
        Build build = resolvedBuild(meta);
        StringBuilder sb = new StringBuilder();
        sb.append("# 一本书的元信息与生成配置。由图书区「图书信息」页或手工编辑维护。\n");
        sb.append("# build 段写什么用什么；不写的项落回 application.yml 的 wiki.* 默认值。\n");
        sb.append("code: ").append(quote(paths.code())).append('\n');
        sb.append("title: ").append(quote(meta.title())).append('\n');
        sb.append("author: ").append(quote(meta.author())).append('\n');
        sb.append("summary: ").append(quote(meta.summary())).append('\n');
        sb.append("status: ").append(quote(meta.status())).append('\n');
        if (notBlank(meta.source())) {
            sb.append("source: ").append(quote(meta.source())).append('\n');
        } else {
            sb.append("source: \"\"\n");
        }
        appendVolumes(sb, meta.volumes());
        sb.append("build:\n");
        sb.append("  base-url: ").append(quote(build.baseUrl())).append('\n');
        sb.append("  publish-chapters: ").append(build.publishChapters()).append('\n');
        sb.append("  strict: ").append(build.strict()).append('\n');
        sb.append("  min-chapters: ").append(build.minChapters()).append('\n');
        Files.writeString(file, sb.toString(), StandardCharsets.UTF_8);
        log.info("已保存书籍配置: {}", file);
    }

    private static void appendVolumes(StringBuilder sb, List<BookMeta.Volume> volumes) {
        if (volumes == null || volumes.isEmpty()) {
            sb.append("volumes: []\n");
            return;
        }
        sb.append("volumes:\n");
        for (BookMeta.Volume v : volumes) {
            sb.append("  - index: ").append(v.index()).append('\n');
            sb.append("    title: ").append(quote(v.title())).append('\n');
        }
    }

    private static String quote(String v) {
        return '"' + (v == null ? "" : v.replace("\\", "\\\\").replace("\"", "\\\"")) + '"';
    }

    /** 异常信息压成一行，页面与日志里都好放。 */
    private static String oneLine(String message) {
        if (message == null || message.isBlank()) {
            return "未知解析错误";
        }
        return message.replaceAll("\\s+", " ").strip();
    }

    private static boolean notBlank(String v) {
        return v != null && !v.isBlank();
    }
}

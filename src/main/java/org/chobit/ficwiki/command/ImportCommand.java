package org.chobit.ficwiki.command;

import org.chobit.ficwiki.cli.WikiExitCode;
import org.chobit.ficwiki.config.WikiProperties;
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
 * import：txt → content/chapters/cNNNN.md。
 *
 * 只做无损清洗（去广告行/去卷完标记/压缩空行），
 * 不修错字 —— quote 字面校验依赖原文一致性，详见面方案 §7.0。
 */
@Component
public class ImportCommand {

    private static final Logger log = LoggerFactory.getLogger(ImportCommand.class);

    private final WikiProperties props;

    public ImportCommand(WikiProperties props) {
        this.props = props;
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
            Charset charset = EncodingDetector.detect(source);
            log.info("编码探测: {}", charset.name());

            String text = Files.readString(source, charset);
            log.info("读取完成: {} 字符", text.length());

            ChapterSplitter.Result result = ChapterSplitter.split(text);
            List<ChapterSplitter.RawChapter> chapters = result.chapters();

            log.info("识别折数: {}", chapters.size());
            log.info("剔除卷首简介 {} 行、广告行 {} 行，舍弃前言 {} 行",
                    result.droppedIntroLines(), result.droppedAdLines(), result.droppedLeadingLines());

            Files.createDirectories(props.chaptersPath());

            int written = 0;
            int skipped = 0;
            long totalWords = 0;

            for (int i = 0; i < chapters.size(); i++) {
                ChapterSplitter.RawChapter ch = chapters.get(i);
                String id = String.format("c%04d", i + 1);
                Path target = props.chaptersPath().resolve(id + ".md");
                totalWords += ch.wordCount();

                if (Files.exists(target) && !force) {
                    skipped++;
                    continue;
                }
                Files.writeString(target, render(id, i + 1, ch), StandardCharsets.UTF_8);
                written++;
            }

            ensureNovelMeta();

            log.info("写入 {} 个文件，跳过 {} 个已存在文件（--force 可覆盖）", written, skipped);
            log.info("总字数: {}", totalWords);
            return WikiExitCode.OK;

        } catch (IOException e) {
            log.error("导入失败: {}", e.getMessage(), e);
            return WikiExitCode.RENDER_FAILED;
        } catch (RuntimeException e) {
            log.error("导入失败: {}", e.getMessage());
            return WikiExitCode.VALIDATION_FAILED;
        }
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

    private void ensureNovelMeta() throws IOException {
        Path meta = props.contentPath().resolve("novel.yml");
        if (Files.exists(meta)) {
            return;
        }
        String yaml = """
                title: "妖刀记"
                author: "默默猴"
                summary: ""
                publishChapters: false
                volumes: []
                """;
        Files.writeString(meta, yaml, StandardCharsets.UTF_8);
        log.info("已生成 {}", meta);
    }

    private static String quote(String value) {
        String v = value == null ? "" : value;
        return "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}

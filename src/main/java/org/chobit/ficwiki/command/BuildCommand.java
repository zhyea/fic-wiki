package org.chobit.ficwiki.command;

import org.chobit.ficwiki.build.SiteBuilder;
import org.chobit.ficwiki.cli.WikiExitCode;
import org.springframework.boot.ApplicationArguments;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * build：content/ → dist/，纯静态产物。
 *
 * <p>产物不依赖任何运行时：没有服务端、没有 Node、没有 JS。打开 dist/index.html 就能看。
 *
 * <p>章节正文是否发布由 {@code content/novel.yml} 的 {@code publishChapters} 决定，默认 false ——
 * 《妖刀记》是在版商业出版物，公开站只放词条与关系（方案 §12.1）。
 */
@Component
public class BuildCommand {

    private final SiteBuilder builder;

    public BuildCommand(SiteBuilder builder) {
        this.builder = builder;
    }

    public int run(ApplicationArguments args) {
        long t0 = System.currentTimeMillis();
        try {
            SiteBuilder.Result r = builder.build();
            long sec = Math.max(1, (System.currentTimeMillis() - t0) / 1000);
            System.out.printf("词条: %d 个，关系: %d 条%n", r.entities(), r.relations());
            System.out.printf("页面: %d 个（含章节页 %d 个）%n", r.pages(), r.chapters());
            System.out.printf("产物: %s%n", "dist/");
            System.out.printf("耗时: %d 秒%n", sec);
            if (r.chapters() == 0) {
                System.out.println("提示: 章节页未生成（publishChapters=false）。这是默认行为，不是错误。");
            }
            return WikiExitCode.OK;
        } catch (IOException e) {
            System.out.println("[ERROR] 生成失败: " + e.getMessage());
            return WikiExitCode.RENDER_FAILED;
        }
    }
}

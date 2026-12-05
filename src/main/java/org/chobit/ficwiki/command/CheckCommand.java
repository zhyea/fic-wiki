package org.chobit.ficwiki.command;

import org.chobit.ficwiki.cli.WikiExitCode;
import org.chobit.ficwiki.content.ChapterLoader;
import org.chobit.ficwiki.content.ContentException;
import org.chobit.ficwiki.model.Chapter;
import org.chobit.ficwiki.model.Entity;
import org.chobit.ficwiki.validate.ChapterValidator;
import org.chobit.ficwiki.validate.Issue;
import org.chobit.ficwiki.validate.Severity;
import org.chobit.ficwiki.validate.WikiValidator;
import org.chobit.ficwiki.wiki.EntityCatalog;
import org.chobit.ficwiki.wiki.EntityCatalogLoader;
import org.springframework.boot.ApplicationArguments;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * check：只校验不写盘。存在 ERROR 即返回 2，可直接作为门禁。
 *
 * <p>两段都要过：章节结构 + 词条。词条段管的是「merge 的承诺是否兑现」——
 * 悬空双链、缺 target、关系类型越界都在这拦下来，否则错到 build 才发作。
 */
@Component
public class CheckCommand {

    private final ChapterLoader chapterLoader;
    private final EntityCatalogLoader catalogLoader;

    public CheckCommand(ChapterLoader chapterLoader, EntityCatalogLoader catalogLoader) {
        this.chapterLoader = chapterLoader;
        this.catalogLoader = catalogLoader;
    }

    public int run(ApplicationArguments args) {
        List<Chapter> chapters;
        try {
            chapters = chapterLoader.loadAll();
        } catch (ContentException e) {
            System.out.println("[ERROR] " + e.getMessage());
            return WikiExitCode.VALIDATION_FAILED;
        }

        List<Issue> issues = new ArrayList<>(ChapterValidator.validate(chapters));

        EntityCatalog catalog = catalogLoader.load();
        issues.addAll(WikiValidator.validate(catalog, chapters));

        long errors = issues.stream().filter(i -> i.level() == Severity.ERROR).count();
        long warns = issues.stream().filter(i -> i.level() == Severity.WARN).count();
        long words = chapters.stream().mapToLong(Chapter::words).sum();
        long published = catalog.entities().stream().filter(Entity::published).count();
        long relations = catalog.entities().stream().mapToLong(e -> e.relations().size()).sum();

        System.out.printf("章节: %d 个，声明总字数 %d%n", chapters.size(), words);
        System.out.printf("词条: %d 个（published %d / draft %d），关系 %d 条%n",
                catalog.entities().size(), published, catalog.entities().size() - published, relations);

        // INFO 只是提示，混在错误堆里会淹掉真问题
        for (Issue issue : issues) {
            if (issue.level() != Severity.INFO) {
                System.out.println(issue.render());
            }
        }
        for (Issue issue : issues) {
            if (issue.level() == Severity.INFO) {
                System.out.println(issue.render());
            }
        }
        System.out.printf("结果: %d ERROR, %d WARN%n", errors, warns);

        return errors > 0 ? WikiExitCode.VALIDATION_FAILED : WikiExitCode.OK;
    }
}

package org.chobit.ficwiki.command;

import org.chobit.ficwiki.cli.WikiExitCode;
import org.chobit.ficwiki.content.ChapterLoader;
import org.chobit.ficwiki.content.ContentException;
import org.chobit.ficwiki.model.Chapter;
import org.chobit.ficwiki.validate.ChapterValidator;
import org.chobit.ficwiki.validate.Issue;
import org.chobit.ficwiki.validate.Severity;
import org.springframework.boot.ApplicationArguments;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * check：只校验不写盘。存在 ERROR 即返回 2，可直接作为门禁。
 */
@Component
public class CheckCommand {

    private final ChapterLoader chapterLoader;

    public CheckCommand(ChapterLoader chapterLoader) {
        this.chapterLoader = chapterLoader;
    }

    public int run(ApplicationArguments args) {
        List<Chapter> chapters;
        try {
            chapters = chapterLoader.loadAll();
        } catch (ContentException e) {
            System.out.println("[ERROR] " + e.getMessage());
            return WikiExitCode.VALIDATION_FAILED;
        }

        List<Issue> issues = ChapterValidator.validate(chapters);

        long errors = issues.stream().filter(i -> i.level() == Severity.ERROR).count();
        long warns = issues.stream().filter(i -> i.level() == Severity.WARN).count();
        long words = chapters.stream().mapToLong(Chapter::words).sum();

        System.out.printf("章节: %d 个，声明总字数 %d%n", chapters.size(), words);
        for (Issue issue : issues) {
            System.out.println(issue.render());
        }
        System.out.printf("结果: %d ERROR, %d WARN%n", errors, warns);

        return errors > 0 ? WikiExitCode.VALIDATION_FAILED : WikiExitCode.OK;
    }
}

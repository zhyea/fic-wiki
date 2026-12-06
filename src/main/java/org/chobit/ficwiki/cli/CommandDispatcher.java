package org.chobit.ficwiki.cli;

import org.chobit.ficwiki.command.BuildCommand;
import org.chobit.ficwiki.command.CheckCommand;
import org.chobit.ficwiki.command.ExtractCommand;
import org.chobit.ficwiki.command.ImportCommand;
import org.chobit.ficwiki.command.MemoryCommand;
import org.chobit.ficwiki.command.MergeCommand;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.Arrays;

/**
 * 按激活的 profile 分发动作。免去 CLI 框架依赖，用法：
 *
 * <pre>
 * java -jar fic-wiki.jar --spring.profiles.active=import  --source=D:/zhy/妖刀记.txt
 * java -jar fic-wiki.jar --spring.profiles.active=extract --volume=1
 * java -jar fic-wiki.jar --spring.profiles.active=merge --min-chapters=2
 * java -jar fic-wiki.jar --spring.profiles.active=memory --op=status|import|export
 * java -jar fic-wiki.jar --spring.profiles.active=check
 * java -jar fic-wiki.jar --spring.profiles.active=build
 * java -jar fic-wiki.jar --spring.profiles.active=studio
 * </pre>
 */
@Component
public class CommandDispatcher implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(CommandDispatcher.class);

    private static final String[] KNOWN_MODES = {"import", "extract", "merge", "check", "build", "memory",
            "studio"};

    private final Environment env;
    private final WikiExitCode exitCode;
    private final ImportCommand importCommand;
    private final ExtractCommand extractCommand;
    private final MergeCommand mergeCommand;
    private final MemoryCommand memoryCommand;
    private final CheckCommand checkCommand;
    private final BuildCommand buildCommand;

    public CommandDispatcher(Environment env,
                             WikiExitCode exitCode,
                             ImportCommand importCommand,
                             ExtractCommand extractCommand,
                             MergeCommand mergeCommand,
                             MemoryCommand memoryCommand,
                             CheckCommand checkCommand,
                             BuildCommand buildCommand) {
        this.env = env;
        this.exitCode = exitCode;
        this.importCommand = importCommand;
        this.extractCommand = extractCommand;
        this.mergeCommand = mergeCommand;
        this.memoryCommand = memoryCommand;
        this.checkCommand = checkCommand;
        this.buildCommand = buildCommand;
    }

    @Override
    public void run(ApplicationArguments args) {
        // studio 是 application.yml 里的 spring.profiles.default，不在 active 里 ——
        // 只看 active 会把「默认启动工作台」误判成 check（踩过）。
        String[] active = env.getActiveProfiles();
        String[] defaults = env.getDefaultProfiles();
        String mode = active.length > 0 ? active[0]
                : (defaults.length > 0 ? defaults[0] : "check");

        log.info("模式: {}", mode);

        switch (mode) {
            case "import" -> exitCode.set(importCommand.run(args));
            case "extract" -> exitCode.set(extractCommand.run(args));
            case "merge" -> exitCode.set(mergeCommand.run(args));
            case "memory" -> exitCode.set(memoryCommand.run(args));
            case "check" -> exitCode.set(checkCommand.run(args));
            case "build" -> exitCode.set(buildCommand.run(args));
            case "studio" -> {
                log.info("studio 模式：http://127.0.0.1:8420 （仅回环地址，不对外暴露）");
                log.info("页面：/workbench 工作台 · / 总览 · /chapters 章节 · /volumes 卷结构 · /graph 关系图 · /settings 配置");
            }
            default -> {
                log.error("未知模式 '{}'，支持: {}", mode, Arrays.toString(KNOWN_MODES));
                exitCode.set(WikiExitCode.USAGE_ERROR);
            }
        }
    }
}

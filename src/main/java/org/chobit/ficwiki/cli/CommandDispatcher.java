package org.chobit.ficwiki.cli;

import org.chobit.ficwiki.command.CheckCommand;
import org.chobit.ficwiki.command.ImportCommand;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.Arrays;

/**
 * 按激活的 profile 分发动作。免去 CLI 框架依赖，用法与方案文档一致：
 *
 * <pre>
 * java -jar novel-wiki.jar --spring.profiles.active=import --source=...
 * java -jar novel-wiki.jar --spring.profiles.active=check
 * java -jar novel-wiki.jar --spring.profiles.active=build
 * java -jar novel-wiki.jar --spring.profiles.active=studio
 * </pre>
 */
@Component
public class CommandDispatcher implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(CommandDispatcher.class);

    private final Environment env;
    private final WikiExitCode exitCode;
    private final ImportCommand importCommand;
    private final CheckCommand checkCommand;

    public CommandDispatcher(Environment env,
                             WikiExitCode exitCode,
                             ImportCommand importCommand,
                             CheckCommand checkCommand) {
        this.env = env;
        this.exitCode = exitCode;
        this.importCommand = importCommand;
        this.checkCommand = checkCommand;
    }

    @Override
    public void run(ApplicationArguments args) {
        String[] profiles = env.getActiveProfiles();
        String mode = profiles.length > 0 ? profiles[0] : "check";

        log.info("模式: {}", mode);

        switch (mode) {
            case "import" -> exitCode.set(importCommand.run(args));
            case "check" -> exitCode.set(checkCommand.run(args));
            case "studio" -> {
                log.info("studio 模式：http://127.0.0.1:8420 （仅回环地址，不对外暴露）");
                log.info("页面：/ 总览 · /chapters 章节 · /volumes 卷结构 · /graph 关系图 · /settings 模型配置");
            }
            default -> {
                log.error("未知模式 '{}'，可用: import / check / build / studio（当前支持: {}）",
                        mode, Arrays.toString(new String[]{"import", "check", "studio"}));
                exitCode.set(WikiExitCode.USAGE_ERROR);
            }
        }
    }
}

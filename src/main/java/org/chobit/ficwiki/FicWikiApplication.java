package org.chobit.ficwiki;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * 数据源走 Spring 标准装配（{@code spring.datasource.*} + HikariCP），建表走
 * {@code spring.sql.init.schema-locations}，DAO 走 MyBatis。
 *
 * <p>为了让 {@code check} / {@code build} 在数据库没开时也能跑（它们根本不读记忆库），
 * 连接池配成「不预热」：{@code minimum-idle: 0} + {@code initialization-fail-timeout: -1}，
 * 建表脚本 {@code continue-on-error: true}。库没开时启动照过，第一次真正查库才报错，
 * 而且报错信息会带到页面上（见 {@code MemoryHealthAdvice}）。
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class FicWikiApplication {

    private static final String PROFILE_ARG = "--spring.profiles.active=";

    public static void main(String[] args) {
        boolean cli = isCli(args);

        SpringApplication app = new SpringApplication(FicWikiApplication.class);
        if (cli) {
            // CLI 模式不需要内嵌容器。不关掉它，命令跑完 Tomcat 线程还挂着、进程永不退出，
            // 退出码也就永远拿不到 —— 门禁靠退出码，这一步不能含糊。
            app.setWebApplicationType(WebApplicationType.NONE);
        }

        ConfigurableApplicationContext ctx = app.run(args);

        if (cli) {
            // SpringApplication.exit 取 ExitCodeGenerator（WikiExitCode）里的真实结果：
            // 0 通过 / 2 校验失败 / 3 渲染异常 / 64 用法错误。
            System.exit(SpringApplication.exit(ctx));
        }
    }

    /**
     * 显式给了 {@code --spring.profiles.active} 且不是 studio → 命令行模式。
     * 没给就走 {@code application.yml} 的 {@code spring.profiles.default: studio}（常驻工作台）。
     */
    private static boolean isCli(String[] args) {
        for (String arg : args) {
            if (arg.startsWith(PROFILE_ARG)) {
                return !arg.substring(PROFILE_ARG.length()).contains("studio");
            }
        }
        return false;
    }
}

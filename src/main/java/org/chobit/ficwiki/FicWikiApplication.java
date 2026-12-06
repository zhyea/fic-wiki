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

    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(FicWikiApplication.class);
        ConfigurableApplicationContext ctx = app.run(args);

        // 只有 CLI 模式（import / check / build）才立刻退出并把退出码交给系统；
        // studio 是常驻 servlet 容器，这里 exit 会把刚启动的服务直接关掉。
//        if (app.getWebApplicationType() == WebApplicationType.NONE) {
//            System.exit(SpringApplication.exit(ctx));
//        }
    }
}

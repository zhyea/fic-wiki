package org.chobit.ficwiki;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.ConfigurableApplicationContext;

@SpringBootApplication
@ConfigurationPropertiesScan
public class FicWikiApplication {

    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(FicWikiApplication.class);
        ConfigurableApplicationContext ctx = app.run(args);

        // 只有 CLI 模式（import / check / build）才立刻退出并把退出码交给系统；
        // studio 是常驻 servlet 容器，这里 exit 会把刚启动的服务直接关掉。
        if (app.getWebApplicationType() == WebApplicationType.NONE) {
            System.exit(SpringApplication.exit(ctx));
        }
    }
}

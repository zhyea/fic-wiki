package org.chobit.ficwiki.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;

@ConfigurationProperties(prefix = "wiki")
public record WikiProperties(
        String contentDir,
        String distDir,
        String baseUrl,
        boolean publishChapters,
        boolean strict,
        Ollama ollama,
        Memory memory
) {

    public Path contentPath() {
        return Path.of(contentDir).toAbsolutePath().normalize();
    }

    public Path chaptersPath() {
        return contentPath().resolve("chapters");
    }

    public Path wikiPath() {
        return contentPath().resolve("wiki");
    }

    public Path aiPath() {
        return contentPath().resolve("_ai");
    }

    public Path distPath() {
        return Path.of(distDir).toAbsolutePath().normalize();
    }

    public record Ollama(
            String baseUrl,
            String model,
            int numCtx,
            double temperature,
            int numPredict,
            String keepAlive,
            int timeoutSeconds
    ) {
    }

    /**
     * 记忆库配置：人工判定存在哪。
     *
     * <p>{@code mode=db}（默认）把判定落数据库，{@code content/_review/memory.yml} 退化成
     * 迁移来源与导出快照；{@code mode=file} 保留旧行为，只读写那个 YAML —— CI 与离线环境用它，
     * 因为构建机不该为了读十几个判定去连一个数据库。
     *
     * <p>配置缺省（整个 {@code wiki.memory} 不写）按 file 处理：没配库就是没库，不去猜。
     */
    public record Memory(String mode, String jdbcUrl, String username, String password, boolean autoImport) {

        public static final String MODE_FILE = "file";

        public boolean isDb() {
            return mode != null && !MODE_FILE.equalsIgnoreCase(mode.strip());
        }

        /** 从 jdbc-url 里取库名：{@code jdbc:mysql://host:port/db?a=b} → {@code db}。 */
        public String database() {
            String head = urlHead();
            int begin = head.indexOf("//");
            int slash = begin < 0 ? -1 : head.indexOf('/', begin + 2);
            if (slash < 0 || slash == head.length() - 1) {
                return "";
            }
            return head.substring(slash + 1);
        }

        /** 去掉库名后的服务端地址，用于建库：{@code jdbc:mysql://host:port/?a=b}。 */
        public String serverUrl() {
            String head = urlHead();
            int begin = head.indexOf("//");
            int slash = begin < 0 ? -1 : head.indexOf('/', begin + 2);
            String prefix = slash < 0 ? head + "/" : head.substring(0, slash + 1);
            return prefix + params();
        }

        /** 主机与端口，仅用于显示。 */
        public String host() {
            String head = urlHead();
            int begin = head.indexOf("//");
            if (begin < 0) {
                return "";
            }
            int slash = head.indexOf('/', begin + 2);
            return slash < 0 ? head.substring(begin + 2) : head.substring(begin + 2, slash);
        }

        private String urlHead() {
            String url = jdbcUrl == null ? "" : jdbcUrl.strip();
            int q = url.indexOf('?');
            return q < 0 ? url : url.substring(0, q);
        }

        private String params() {
            String url = jdbcUrl == null ? "" : jdbcUrl.strip();
            int q = url.indexOf('?');
            return q < 0 ? "" : url.substring(q);
        }
    }
}

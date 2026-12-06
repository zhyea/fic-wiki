package org.chobit.ficwiki.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;

/**
 * 全局配置（跟机器/项目走的部分）。
 *
 * <p>与「书」相关的东西不在这里：书名、发布前缀、是否渲染正文、门槛这些都在
 * {@code content/books/<code>/book.yml} 里，切书即切配置。本文件里的同名项只作为
 * <b>新书默认值</b>。
 */
@ConfigurationProperties(prefix = "wiki")
public record WikiProperties(
        String contentDir,
        String distDir,
        String baseUrl,
        boolean publishChapters,
        boolean strict,
        int minChapters,
        Memory memory,
        Ollama ollama
) {

    public Path contentRoot() {
        return Path.of(contentDir).toAbsolutePath().normalize();
    }

    public Path distRoot() {
        return Path.of(distDir).toAbsolutePath().normalize();
    }

    /**
     * 项目根：{@code content/} 的上一级。
     *
     * <p>只给「跟项目走、跟书无关」的东西用（例如 {@code check} 输出相对路径）。
     * 书的目录一律从 {@code content/books/<code>} 推导，别在这里拼。
     */
    public Path projectRoot() {
        Path content = contentRoot();
        Path parent = content.getParent();
        return parent == null ? Path.of("").toAbsolutePath().normalize() : parent;
    }

    /** 记忆库：存哪 + 首次是否自动迁移。连接信息走 {@code spring.datasource.*}。 */
    public record Memory(String mode, boolean autoImport) {

        public static final String MODE_FILE = "file";

        public boolean isDb() {
            return mode == null || !MODE_FILE.equalsIgnoreCase(mode.strip());
        }
    }

    public record Ollama(
            String baseUrl,
            String model,
            int numCtx,
            double temperature,
            int numPredict,
            int chunkChars,
            String keepAlive,
            int timeoutSeconds
    ) {
    }
}

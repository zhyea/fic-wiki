package org.chobit.ficwiki.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;

@ConfigurationProperties(prefix = "wiki")
public record WikiProperties(
        String contentDir,
        String templatesDir,
        String staticDir,
        String distDir,
        String baseUrl,
        boolean publishChapters,
        boolean strict,
        Ollama ollama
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

    public Path templatesPath() {
        return Path.of(templatesDir).toAbsolutePath().normalize();
    }

    public Path staticPath() {
        return Path.of(staticDir).toAbsolutePath().normalize();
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
}

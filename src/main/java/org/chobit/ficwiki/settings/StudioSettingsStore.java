package org.chobit.ficwiki.settings;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import org.chobit.ficwiki.config.WikiProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * studio 配置的读写。
 *
 * <p>落盘位置固定在项目根的 {@code config/studio.yml}：jar 内的 application.yml 无法回写，
 * 因此页面保存的值单独存一份覆盖层。读取时以 {@code wiki.ollama} 为默认值，文件存在则整体覆盖。
 */
@Component
public class StudioSettingsStore {

    private static final Logger log = LoggerFactory.getLogger(StudioSettingsStore.class);

    private final WikiProperties props;
    private final ObjectMapper yaml = new ObjectMapper(new YAMLFactory());

    public StudioSettingsStore(WikiProperties props) {
        this.props = props;
    }

    /** 覆盖层文件：{@code <项目根>/config/studio.yml}。 */
    public Path file() {
        Path content = props.contentPath();
        Path root = content.getParent() == null ? Path.of("").toAbsolutePath() : content.getParent();
        return root.resolve("config").resolve("studio.yml");
    }

    public boolean exists() {
        return Files.isRegularFile(file());
    }

    public Instant lastModified() {
        try {
            return Files.getLastModifiedTime(file()).toInstant();
        } catch (IOException e) {
            return null;
        }
    }

    /** 默认值来自 application.yml。 */
    public ModelSettings defaults() {
        WikiProperties.Ollama o = props.ollama();
        ModelSettings s = new ModelSettings();
        if (o != null) {
            if (notBlank(o.baseUrl())) {
                s.setBaseUrl(o.baseUrl());
            }
            if (notBlank(o.model())) {
                s.setModel(o.model());
            }
            if (o.numCtx() > 0) {
                s.setNumCtx(o.numCtx());
            }
            s.setTemperature(o.temperature());
            if (o.numPredict() > 0) {
                s.setNumPredict(o.numPredict());
            }
            if (notBlank(o.keepAlive())) {
                s.setKeepAlive(o.keepAlive());
            }
            if (o.timeoutSeconds() > 0) {
                s.setTimeoutSeconds(o.timeoutSeconds());
            }
        }
        return s;
    }

    /** 当前生效配置：文件存在则覆盖默认值；文件损坏时回退默认并记日志，不让页面崩。 */
    public ModelSettings load() {
        ModelSettings base = defaults();
        Path f = file();
        if (!Files.isRegularFile(f)) {
            return base;
        }
        try {
            ModelSettings loaded = yaml.readValue(f.toFile(), ModelSettings.class);
            return merge(base, loaded);
        } catch (IOException e) {
            log.warn("config/studio.yml 解析失败，回退 application.yml 默认值: {}", e.getMessage());
            return base;
        }
    }

    private static ModelSettings merge(ModelSettings base, ModelSettings loaded) {
        if (loaded == null) {
            return base;
        }
        if (notBlank(loaded.getBaseUrl())) {
            base.setBaseUrl(loaded.getBaseUrl());
        }
        if (notBlank(loaded.getModel())) {
            base.setModel(loaded.getModel());
        }
        if (loaded.getNumCtx() > 0) {
            base.setNumCtx(loaded.getNumCtx());
        }
        if (loaded.getTemperature() >= 0) {
            base.setTemperature(loaded.getTemperature());
        }
        if (loaded.getNumPredict() > 0) {
            base.setNumPredict(loaded.getNumPredict());
        }
        if (loaded.getChunkChars() > 0) {
            base.setChunkChars(loaded.getChunkChars());
        }
        if (notBlank(loaded.getKeepAlive())) {
            base.setKeepAlive(loaded.getKeepAlive());
        }
        if (loaded.getTimeoutSeconds() > 0) {
            base.setTimeoutSeconds(loaded.getTimeoutSeconds());
        }
        return base;
    }

    /** 规范化 + 校验，返回中文错误信息；空列表表示通过。 */
    public List<String> validate(ModelSettings s) {
        List<String> errors = new ArrayList<>();
        if (s == null) {
            errors.add("配置为空");
            return errors;
        }
        String baseUrl = s.getBaseUrl() == null ? "" : s.getBaseUrl().trim();
        if (baseUrl.isEmpty()) {
            errors.add("Ollama 地址不能为空");
        } else if (!baseUrl.startsWith("http://") && !baseUrl.startsWith("https://")) {
            errors.add("Ollama 地址必须以 http:// 或 https:// 开头");
        }
        if (notBlank(s.getModel())) {
            s.setModel(s.getModel().trim());
        } else {
            errors.add("模型名不能为空");
        }
        if (s.getNumCtx() < 512 || s.getNumCtx() > 131072) {
            errors.add("num_ctx 需在 512 – 131072 之间");
        }
        if (s.getTemperature() < 0 || s.getTemperature() > 2) {
            errors.add("temperature 需在 0 – 2 之间");
        }
        if (s.getNumPredict() < 64 || s.getNumPredict() > 32768) {
            errors.add("num_predict 需在 64 – 32768 之间");
        }
        if (s.getChunkChars() < 400 || s.getChunkChars() > 8192) {
            errors.add("分块字数需在 400 – 8192 之间");
        }
        if (s.getTimeoutSeconds() < 10 || s.getTimeoutSeconds() > 7200) {
            errors.add("超时需在 10 – 7200 秒之间");
        }
        String keepAlive = s.getKeepAlive() == null ? "" : s.getKeepAlive().trim();
        if (keepAlive.isEmpty()) {
            errors.add("keep_alive 不能为空（可用 20m / 1h / -1）");
        } else if (!keepAlive.matches("-1|\\d+(s|m|h)")) {
            errors.add("keep_alive 格式应为 30s / 20m / 1h / -1");
        }
        s.setBaseUrl(baseUrl);
        s.setKeepAlive(keepAlive);
        return errors;
    }

    /** 写盘。手工拼 YAML 是为了保留注释与固定字段顺序，便于 git diff 阅读。 */
    public void save(ModelSettings s) throws IOException {
        Path f = file();
        Files.createDirectories(f.getParent());
        String text = """
                # studio「模型配置」页写入的覆盖层，优先于 application.yml 的 wiki.ollama。
                # 该文件进 git：模型选择属于项目配置，不随机器变化。
                base-url: "%s"
                model: "%s"
                num-ctx: %d
                temperature: %s
                num-predict: %d
                chunk-chars: %d
                keep-alive: "%s"
                timeout-seconds: %d
                """.formatted(
                esc(s.getBaseUrl()), esc(s.getModel()), s.getNumCtx(),
                trimNumber(s.getTemperature()), s.getNumPredict(), s.getChunkChars(),
                esc(s.getKeepAlive()), s.getTimeoutSeconds());
        Files.writeString(f, text, StandardCharsets.UTF_8);
        log.info("已保存模型配置: {}", f);
    }

    private static String trimNumber(double v) {
        if (v == Math.rint(v)) {
            return String.valueOf((long) v);
        }
        return String.valueOf(v);
    }

    private static String esc(String v) {
        return v == null ? "" : v.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static boolean notBlank(String v) {
        return v != null && !v.isBlank();
    }
}

package org.chobit.ficwiki.content;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import org.chobit.ficwiki.config.WikiProperties;
import org.chobit.ficwiki.model.NovelMeta;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * 读取 content/novel.yml。文件缺失或损坏时给默认值，让 studio 页面永远能渲染。
 */
@Component
public class NovelMetaLoader {

    private static final Logger log = LoggerFactory.getLogger(NovelMetaLoader.class);

    private final WikiProperties props;
    private final ObjectMapper yaml = new ObjectMapper(new YAMLFactory());

    public NovelMetaLoader(WikiProperties props) {
        this.props = props;
    }

    public NovelMeta load() {
        Path file = props.contentPath().resolve("novel.yml");
        if (!Files.isRegularFile(file)) {
            return fallback();
        }
        try {
            NovelMeta meta = yaml.readValue(file.toFile(), NovelMeta.class);
            return meta == null ? fallback() : meta;
        } catch (IOException e) {
            log.warn("novel.yml 解析失败，使用默认值: {}", e.getMessage());
            return fallback();
        }
    }

    private static NovelMeta fallback() {
        return new NovelMeta("未命名", "", "", List.of(), false);
    }
}

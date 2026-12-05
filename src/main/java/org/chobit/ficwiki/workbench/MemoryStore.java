package org.chobit.ficwiki.workbench;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator;
import org.chobit.ficwiki.config.WikiProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/**
 * 工作台记忆的读写：{@code content/_review/memory.yml}。
 *
 * <p>三条纪律：
 * <ul>
 *   <li><b>每次读盘不缓存</b> —— 记忆是人工成果，用户可能直接开编辑器改 YAML，
 *       缓存会让两边打架；</li>
 *   <li><b>读-改-写加锁</b> —— 页面并发点判定时不能丢更新；</li>
 *   <li><b>先写临时文件再原子替换</b> —— 写一半崩掉不能把已有的判定带走。</li>
 * </ul>
 */
@Component
public class MemoryStore {

    private static final Logger log = LoggerFactory.getLogger(MemoryStore.class);

    private static final String HEADER = """
            # 工作台记忆：人工判定与审稿进度。
            # 这个文件是人的成果，抽取重跑不会覆盖它 —— 词条合并阶段以它为最高优先级。
            # people:    keep 保留 / drop 忽略 / alias 归并到 alias-of
            # relations: confirm 确认 / reject 否决，键为 from|to|kind
            # chapters:  reviewed 标记这章已人工过目
            """;

    private final WikiProperties props;
    private final ReentrantLock lock = new ReentrantLock();
    private final ObjectMapper yaml = new ObjectMapper(YAMLFactory.builder()
            .disable(YAMLGenerator.Feature.WRITE_DOC_START_MARKER)
            .build());

    public MemoryStore(WikiProperties props) {
        this.props = props;
        this.yaml.enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
    }

    public Path file() {
        return props.contentPath().resolve("_review").resolve("memory.yml");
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

    /** 读当前记忆；文件不存在或损坏时返回空记忆，不让页面崩。 */
    public WorkbenchMemory load() {
        lock.lock();
        try {
            return loadUnlocked();
        } finally {
            lock.unlock();
        }
    }

    private WorkbenchMemory loadUnlocked() {
        Path f = file();
        if (!Files.isRegularFile(f)) {
            return new WorkbenchMemory();
        }
        try {
            WorkbenchMemory memory = yaml.readValue(f.toFile(), WorkbenchMemory.class);
            return memory == null ? new WorkbenchMemory() : memory;
        } catch (IOException e) {
            // 记忆文件坏了不能静默变空：留一份 .broken 供人工抢救，然后继续用空记忆。
            Path broken = f.resolveSibling("memory.yml.broken");
            try {
                Files.copy(f, broken, StandardCopyOption.REPLACE_EXISTING);
                log.error("记忆文件解析失败，已备份到 {}，本次按空记忆运行: {}", broken, e.getMessage());
            } catch (IOException copyError) {
                log.error("记忆文件解析失败且备份失败: {}", e.getMessage());
            }
            return new WorkbenchMemory();
        }
    }

    /**
     * 读-改-写：在一次加锁里完成，保证并发点判定不丢更新。
     */
    public WorkbenchMemory update(Consumer<WorkbenchMemory> mutation) throws IOException {
        lock.lock();
        try {
            WorkbenchMemory memory = loadUnlocked();
            mutation.accept(memory);
            saveUnlocked(memory);
            return memory;
        } finally {
            lock.unlock();
        }
    }

    public void save(WorkbenchMemory memory) throws IOException {
        lock.lock();
        try {
            saveUnlocked(memory);
        } finally {
            lock.unlock();
        }
    }

    private void saveUnlocked(WorkbenchMemory memory) throws IOException {
        Path f = file();
        Files.createDirectories(f.getParent());
        String body = yaml.writeValueAsString(memory);
        Path tmp = f.resolveSibling("memory.yml.tmp");
        Files.writeString(tmp, HEADER + body, StandardCharsets.UTF_8);
        try {
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}

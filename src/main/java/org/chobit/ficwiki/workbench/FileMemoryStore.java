package org.chobit.ficwiki.workbench;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator;
import org.chobit.ficwiki.config.WikiProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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
 * 记忆的文件实现：{@code content/_review/memory.yml}。
 *
 * <p>两种身份：{@code wiki.memory.mode=file} 时它就是权威副本（离线 / CI 用）；
 * 入库模式下它退化成<b>迁移来源与导出快照</b> —— 权威副本在数据库，
 * 这个文件由 {@code memory --op=export} 刷新；入库模式下直接手改它不生效，
 * 要跑 {@code memory --op=import} 才进库。
 *
 * <p>三条纪律（与入库前一致）：
 * <ul>
 *   <li><b>每次读盘不缓存</b> —— 记忆是人工成果，用户可能直接开编辑器改 YAML，
 *       缓存会让两边打架；</li>
 *   <li><b>读-改-写加锁</b> —— 页面并发点判定时不能丢更新；</li>
 *   <li><b>先写临时文件再原子替换</b> —— 写一半崩掉不能把已有的判定带走。</li>
 * </ul>
 */
public class FileMemoryStore implements MemoryRepository {

    private static final Logger log = LoggerFactory.getLogger(FileMemoryStore.class);

    static final String HEADER = """
            # 工作台记忆：人工判定与审稿进度。
            # 这个文件是人的成果，抽取重跑不会覆盖它 —— 词条合并阶段以它为最高优先级。
            # 存法由 wiki.memory.mode 决定：
            #   db（默认）  权威副本在数据库；本文件是迁移来源 / 导出快照。
            #               手改之后要跑 memory --op=import --force 才生效。
            #   file        本文件就是权威副本，直接编辑、刷新即生效。
            # people:    keep 保留 / drop 忽略 / alias 归并到 alias-of
            # relations: confirm 确认 / reject 否决，键为 from|to|kind
            # chapters:  reviewed 标记这章已人工过目
            """;

    private final WikiProperties props;
    private final ReentrantLock lock = new ReentrantLock();
    private final ObjectMapper yaml = new ObjectMapper(YAMLFactory.builder()
            .disable(YAMLGenerator.Feature.WRITE_DOC_START_MARKER)
            .build());

    public FileMemoryStore(WikiProperties props) {
        this.props = props;
        this.yaml.enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
    }

    public Path file() {
        return props.contentPath().resolve("_review").resolve("memory.yml");
    }

    @Override
    public boolean exists() {
        return Files.isRegularFile(file());
    }

    @Override
    public Instant lastModified() {
        try {
            return Files.getLastModifiedTime(file()).toInstant();
        } catch (IOException e) {
            return null;
        }
    }

    /** 读当前记忆；文件不存在或损坏时返回空记忆，不让页面崩。 */
    @Override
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
    @Override
    public WorkbenchMemory update(Consumer<WorkbenchMemory> mutation) throws IOException {
        lock.lock();
        try {
            WorkbenchMemory memory = loadUnlocked();
            mutation.accept(memory);
            saveUnlocked(memory, HEADER);
            return memory;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void save(WorkbenchMemory memory) throws IOException {
        save(memory, HEADER);
    }

    /** 指定文件头的落盘：导出快照要换一句说明，免得被当成权威副本手改。 */
    public void save(WorkbenchMemory memory, String header) throws IOException {
        lock.lock();
        try {
            saveUnlocked(memory, header);
        } finally {
            lock.unlock();
        }
    }

    private void saveUnlocked(WorkbenchMemory memory, String header) throws IOException {
        Path f = file();
        Files.createDirectories(f.getParent());
        String body = yaml.writeValueAsString(memory);
        Path tmp = f.resolveSibling("memory.yml.tmp");
        Files.writeString(tmp, header + body, StandardCharsets.UTF_8);
        try {
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    @Override
    public String describe() {
        return relative(file());
    }

    @Override
    public boolean available() {
        return true;
    }

    @Override
    public String healthMessage() {
        return null;
    }

    /** 显示用的相对路径；不在工作目录下就退回绝对路径。 */
    public static String relative(Path path) {
        Path abs = path.toAbsolutePath().normalize();
        Path cwd = Path.of("").toAbsolutePath().normalize();
        return abs.startsWith(cwd) ? cwd.relativize(abs).toString().replace('\\', '/') : abs.toString();
    }
}

package org.chobit.ficwiki.workbench;

import java.io.IOException;
import java.time.Instant;
import java.util.function.Consumer;

/**
 * 工作台记忆的存储契约：人工判定与审稿进度，存在哪由配置决定。
 *
 * <p>两种实现：{@link MybatisMemoryStore}（默认，判定入库，按 {@code book_code} 隔离）与
 * {@link FileMemoryStore}（{@code content/books/<code>/_review/memory.yml}，兼容旧行为 / CI 离线用）。
 * 调用方只认这个接口，换存储不动业务代码。
 *
 * <p>约定三条：
 * <ul>
 *   <li>{@link #load()} 在存储不可用时返回<b>空记忆</b>而不是抛异常 —— 页面还能打开，
 *       但 {@link #available()} 为 false，界面会挂告警；</li>
 *   <li>写操作（{@link #update} / {@link #save}）在不可用时必须抛出 {@link IOException}，
 *       不允许"写了个寂寞"；</li>
 *   <li>{@link #update} 是读-改-写的一次加锁：并发点判定不能丢更新。</li>
 * </ul>
 */
public interface MemoryRepository {

    WorkbenchMemory load();

    WorkbenchMemory update(Consumer<WorkbenchMemory> mutation) throws IOException;

    void save(WorkbenchMemory memory) throws IOException;

    /** 存储里是否已有任何一条判定。 */
    boolean exists();

    Instant lastModified();

    /** 人话描述存储位置，给页面和命令行显示。 */
    String describe();

    /** 存储是否可用；DB 模式下会触发一次连接与建表。 */
    boolean available();

    /** 不可用的原因；可用时为 null。 */
    String healthMessage();
}

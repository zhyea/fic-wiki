package org.chobit.ficwiki.config;

import org.chobit.ficwiki.workbench.FileMemoryStore;
import org.chobit.ficwiki.workbench.JdbcMemoryStore;
import org.chobit.ficwiki.workbench.MemoryRepository;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * 记忆存储选路：{@code wiki.memory.mode} 决定判定落库还是落文件。
 *
 * <p>两个实现都建成 bean（一个给页面用，一个给 {@code memory --op=import/export} 用），
 * 真正被注入到业务里的是标了 {@link Primary} 的那个。数据库连接不在这里建 ——
 * {@link JdbcMemoryStore} 第一次用到时才连，{@code check}/{@code build} 因此不需要数据库。
 */
@Configuration
public class MemoryConfig {

    /** 文件侧：入库模式下它是迁移来源与导出快照。 */
    @Bean
    public FileMemoryStore fileMemoryStore(WikiProperties props) {
        return new FileMemoryStore(props);
    }

    @Bean
    public JdbcMemoryStore jdbcMemoryStore(WikiProperties props, FileMemoryStore file) {
        WikiProperties.Memory cfg = props.memory() == null
                ? new WikiProperties.Memory("db", "", "", "", false)
                : props.memory();
        return new JdbcMemoryStore(cfg, file::load);
    }

    @Bean
    @Primary
    public MemoryRepository memoryRepository(WikiProperties props,
                                             FileMemoryStore file,
                                             JdbcMemoryStore jdbc) {
        return props.memory() != null && props.memory().isDb() ? jdbc : file;
    }
}

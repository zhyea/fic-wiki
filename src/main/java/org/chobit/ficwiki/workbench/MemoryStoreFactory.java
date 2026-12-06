package org.chobit.ficwiki.workbench;

import org.chobit.ficwiki.book.BookEnv;
import org.chobit.ficwiki.config.WikiProperties;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 按书给出记忆存储：每本书一套判定，互不串。
 *
 * <p>两种实现的选择只有一条：{@code wiki.memory.mode}。{@code db} 走 MyBatis，
 * {@code file} 只读写该书目录下的 {@code _review/memory.yml}（CI / 离线用）。
 *
 * <p>缓存的是「书的存储实例」而不是判定本身：判定每次现读，因为它是人工成果，
 * 随时可能被另一个页面或导出命令改掉。
 */
@Component
public class MemoryStoreFactory {

    private final WikiProperties props;
    private final SqlSessionTemplate sqlSession;
    private final TransactionTemplate tx;
    private final String label;
    private final Map<String, MemoryRepository> stores = new ConcurrentHashMap<>();

    public MemoryStoreFactory(WikiProperties props,
                              SqlSessionTemplate sqlSession,
                              PlatformTransactionManager txManager,
                              DataSourceProperties dataSourceProperties) {
        this.props = props;
        this.sqlSession = sqlSession;
        this.tx = new TransactionTemplate(txManager);
        this.label = labelOf(dataSourceProperties.getUrl());
    }

    public MemoryRepository forBook(BookEnv env) {
        return stores.computeIfAbsent(env.code(), code -> create(env));
    }

    private MemoryRepository create(BookEnv env) {
        FileMemoryStore file = new FileMemoryStore(env.paths().review().resolve("memory.yml"));
        if (props.memory() == null || !props.memory().isDb()) {
            return file;
        }
        return new MybatisMemoryStore(env.code(), sqlSession, tx,
                props.memory().autoImport(), file::load, label);
    }

    /** 显示用：数据库 fic_wiki（127.0.0.1:3306）。口令之类当然不进来。 */
    static String labelOf(String jdbcUrl) {
        if (jdbcUrl == null || jdbcUrl.isBlank()) {
            return "数据库";
        }
        String url = jdbcUrl.strip();
        int q = url.indexOf('?');
        String head = q < 0 ? url : url.substring(0, q);
        int begin = head.indexOf("//");
        if (begin < 0) {
            return "数据库";
        }
        int slash = head.indexOf('/', begin + 2);
        String host = slash < 0 ? head.substring(begin + 2) : head.substring(begin + 2, slash);
        String db = slash < 0 ? "" : head.substring(slash + 1);
        return db.isBlank() ? "数据库 " + host : "数据库 " + db + "（" + host + "）";
    }
}

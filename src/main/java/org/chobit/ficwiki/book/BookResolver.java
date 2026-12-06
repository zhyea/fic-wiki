package org.chobit.ficwiki.book;

import org.springframework.boot.ApplicationArguments;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 「现在在操作哪本书」的唯一入口。
 *
 * <p>命令行读 {@code --book=<code>}；页面读 {@code ?book=<code>}，其次 Cookie，最后落到默认书。
 * 默认书的规则只有一条：只有一本就用它，有多本就必须挑 —— 猜错书比报错更贵。
 */
@Component
public class BookResolver {

    public static final String PARAM = "book";
    public static final String COOKIE = "ficwiki_book";

    private final BookCatalog catalog;
    private final BookMetaLoader metaLoader;

    public BookResolver(BookCatalog catalog, BookMetaLoader metaLoader) {
        this.catalog = catalog;
        this.metaLoader = metaLoader;
    }

    public BookEnv resolve(String requestedCode) {
        BookRef ref = requestedCode == null || requestedCode.isBlank()
                ? catalog.defaultBook()
                : catalog.require(requestedCode);
        BookPaths paths = catalog.paths(ref.code());
        BookMetaLoader.Loaded loaded = metaLoader.load(paths);
        return new BookEnv(ref, loaded.meta(), paths,
                metaLoader.resolvedBuild(loaded.meta()), loaded.error());
    }

    /** 命令行：{@code --book} 优先，缺省走默认书规则。 */
    public BookEnv forArgs(ApplicationArguments args) {
        if (!args.containsOption(PARAM)) {
            return resolve(null);
        }
        List<String> values = args.getOptionValues(PARAM);
        String code = values == null || values.isEmpty() ? null : values.get(0);
        return resolve(code);
    }
}

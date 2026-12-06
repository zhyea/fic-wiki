package org.chobit.ficwiki.book;

/**
 * 当前操作的书：书单行 + 元信息 + 目录布局 + 生效的生成配置。
 *
 * <p>命令和页面都只认这一份东西，避免「有的环节读 props.baseUrl、有的环节读 book.yml.build」
 * 这种两套口径。
 *
 * <p>{@code metaError} 非空表示 {@code book.yml} 没读成功、当前用的是默认值 —— 这个状态必须
 * 一路带到页面上，否则用户只会看到「书名怎么变成了 code」这种无从反推的现象。
 */
public record BookEnv(BookRef ref, BookMeta meta, BookPaths paths, BookMetaLoader.Build build,
                      String metaError) {

    public String code() {
        return ref.code();
    }

    public String title() {
        return ref.title();
    }

    /** 配置是否有问题需要显式提示。 */
    public boolean hasMetaError() {
        return metaError != null && !metaError.isBlank();
    }
}

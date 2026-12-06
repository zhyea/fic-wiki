package org.chobit.ficwiki.book;

import java.util.List;

/**
 * {@code content/books/<code>/book.yml} —— 一本书的元信息与该书的生成配置。
 *
 * <p>为什么元信息和生成配置放同一份文件：切书即切配置，不必在「全局配置」和「书」之间来回对表；
 * 一本书想用项目页前缀发布、另一本用根路径，各自写各自的。
 *
 * <p>{@code build} 段用包装类型（{@code Boolean / Integer}）：没写就落回 {@code application.yml}
 * 的全局默认值，而不是被 0 / false 硬盖掉。
 */
public record BookMeta(String code, String title, String author, String summary,
                       String status, String source, List<Volume> volumes, Build build) {

    public BookMeta {
        volumes = volumes == null ? List.of() : List.copyOf(volumes);
    }

    public record Volume(int index, String title) {
    }

    public record Build(String baseUrl, Boolean publishChapters, Boolean strict, Integer minChapters) {
    }
}

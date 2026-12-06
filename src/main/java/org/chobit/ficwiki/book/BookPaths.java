package org.chobit.ficwiki.book;

import java.nio.file.Path;

/**
 * 一本书的目录布局。工作台不是给某一本书写死的，所有路径都从书根推导，不散落在各处。
 *
 * <pre>
 * content/books/&lt;code&gt;/
 * ├── book.yml        元信息 + 该书的生成配置
 * ├── chapters/       正文（import 产出）
 * ├── wiki/           词条（merge 产出）
 * ├── _ai/            抽取中间产物
 * └── _review/        人工判定与备份
 * dist/&lt;code&gt;/         该书静态产物
 * </pre>
 */
public record BookPaths(String code, Path content, Path chapters, Path wiki, Path ai, Path review, Path dist) {

    public static BookPaths of(String code, Path contentRoot, Path distRoot) {
        Path book = contentRoot.resolve("books").resolve(code);
        return new BookPaths(code, book, book.resolve("chapters"), book.resolve("wiki"),
                book.resolve("_ai"), book.resolve("_review"), distRoot.resolve(code));
    }

    public Path bookFile() {
        return content.resolve("book.yml");
    }
}

package org.chobit.ficwiki.book;

import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 建书：目录与 book.yml 一把建好，不留半成品。
 *
 * <p>code 是目录名、URL 参数、库里的 book_code 三处共用的标识，所以只允许
 * {@code [a-z0-9][a-z0-9-]*}：中文书名放 title，code 走 ASCII。
 */
@Service
public class BookService {

    private static final Pattern CODE = Pattern.compile("[a-z0-9][a-z0-9-]{0,63}");

    private final BookCatalog catalog;
    private final BookMetaLoader metaLoader;

    public BookService(BookCatalog catalog, BookMetaLoader metaLoader) {
        this.catalog = catalog;
        this.metaLoader = metaLoader;
    }

    public BookRef create(String code, String title, String author) {
        String c = normalize(code);
        if (catalog.find(c).isPresent()) {
            throw new BookException("已经有一本 code 为 " + c + " 的书");
        }
        BookPaths paths = catalog.paths(c);
        BookMeta meta = new BookMeta(c, title == null || title.isBlank() ? c : title.strip(),
                author == null ? "" : author.strip(), "", "draft", "", null, null);
        try {
            metaLoader.save(paths, meta);
            Files.createDirectories(paths.chapters());
            Files.createDirectories(paths.wiki());
            Files.createDirectories(paths.ai());
            Files.createDirectories(paths.review());
        } catch (IOException e) {
            throw new BookException("建书失败: " + e.getMessage());
        }
        return new BookRef(c, meta.title(), meta.author(), meta.status(), 0);
    }

    public static String normalize(String code) {
        String c = code == null ? "" : code.strip().toLowerCase(Locale.ROOT);
        if (!CODE.matcher(c).matches()) {
            throw new BookException("code 只能用小写字母、数字与短横线（如 yedaoji）: " + code);
        }
        return c;
    }
}

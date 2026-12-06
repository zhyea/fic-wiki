package org.chobit.ficwiki.book;

import org.chobit.ficwiki.config.WikiProperties;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * 书单：直接扫 {@code content/books/*} 得出来，没有额外的登记表。
 *
 * <p>目录即书 —— 加一本书就是建一个目录、放一份 book.yml，不需要改代码、也不需要和数据库对账。
 * 唯一的「登记」是文件系统本身，所以不存在书单与目录不一致这种问题。
 */
@Component
public class BookCatalog {

    private final WikiProperties props;
    private final BookMetaLoader metaLoader;

    public BookCatalog(WikiProperties props, BookMetaLoader metaLoader) {
        this.props = props;
        this.metaLoader = metaLoader;
    }

    public Path booksRoot() {
        return props.contentRoot().resolve("books");
    }

    public BookPaths paths(String code) {
        return BookPaths.of(code, props.contentRoot(), props.distRoot());
    }

    /** 全部书，按 code 排序；只认带 book.yml 的目录。 */
    public List<BookRef> all() {
        Path root = booksRoot();
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        List<BookRef> out = new ArrayList<>();
        try (Stream<Path> stream = Files.list(root)) {
            for (Path dir : stream.filter(Files::isDirectory).sorted(Comparator.comparing(Path::getFileName)).toList()) {
                String code = dir.getFileName().toString();
                BookPaths paths = paths(code);
                if (!Files.isRegularFile(paths.bookFile())) {
                    continue;
                }
                BookMeta meta = metaLoader.meta(paths);
                out.add(new BookRef(code, meta.title(), meta.author(), meta.status(), countChapters(paths)));
            }
        } catch (IOException e) {
            return List.of();
        }
        return out;
    }

    public Optional<BookRef> find(String code) {
        if (code == null || code.isBlank()) {
            return Optional.empty();
        }
        return all().stream().filter(b -> b.code().equals(code.strip())).findFirst();
    }

    /** 取书；找不到就抛，附上现有书单，别让人猜。 */
    public BookRef require(String code) {
        return find(code).orElseThrow(() -> new BookException(
                code == null || code.isBlank()
                        ? "未指定书籍（用 --book=<code>；现有: " + codes() + "）"
                        : "没有这本书: " + code + "（现有: " + codes() + "）"));
    }

    /** 没指定 code 时的默认书：只有一本就直接用它，多本则要求显式指定。 */
    public BookRef defaultBook() {
        List<BookRef> books = all();
        if (books.size() == 1) {
            return books.get(0);
        }
        if (books.isEmpty()) {
            throw new BookException("content/books 下没有书，先用工作台或 import 建一本");
        }
        throw new BookException("有多本书，必须用 --book=<code> 指定；现有: " + codes());
    }

    public String codes() {
        return all().stream().map(BookRef::code).reduce((a, b) -> a + ", " + b).orElse("（无）");
    }

    private static int countChapters(BookPaths paths) {
        if (!Files.isDirectory(paths.chapters())) {
            return 0;
        }
        try (Stream<Path> stream = Files.list(paths.chapters())) {
            return (int) stream.filter(p -> p.getFileName().toString().endsWith(".md")).count();
        } catch (IOException e) {
            return 0;
        }
    }
}

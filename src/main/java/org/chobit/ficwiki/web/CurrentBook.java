package org.chobit.ficwiki.web;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.chobit.ficwiki.book.BookCatalog;
import org.chobit.ficwiki.book.BookEnv;
import org.chobit.ficwiki.book.BookRef;
import org.chobit.ficwiki.book.BookResolver;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 页面上「现在看的是哪本书」的唯一入口。
 *
 * <p>优先级：{@code ?book=<code>} &gt; Cookie {@code ficwiki_book} &gt; 书单第一本。
 * 与命令行的区别有两处，都是为了「页面不要 500」：
 * <ul>
 *   <li>没有书时返回 {@code null}，页面渲染空态并给出建书入口，而不是抛错；</li>
 *   <li>{@code ?book=} 指向不存在的书时退回第一本，并把原因带到页面上显式提示 ——
 *       静默忽略和 500 都会让人以为数据丢了。</li>
 * </ul>
 *
 * <p>一次请求只解析一次（缓存进 request attribute）：同一页里控制器、Advice、模板各自要书，
 * 不能各扫一遍 {@code content/books}。
 */
@Component
public class CurrentBook {

    /** 解析结果的 request attribute 名。 */
    private static final String ATTR = CurrentBook.class.getName() + ".selection";

    /** 提示语的 model attribute 名（由 {@code BookModelAdvice} 注入模板）。 */
    public static final String NOTICE = "bookNotice";

    /** Cookie 有效期 30 天，避免每开一个页面都要重选。 */
    private static final int COOKIE_MAX_AGE = 30 * 24 * 60 * 60;

    private final BookCatalog catalog;
    private final BookResolver resolver;

    public CurrentBook(BookCatalog catalog, BookResolver resolver) {
        this.catalog = catalog;
        this.resolver = resolver;
    }

    /** 当前书；没有任何书时为 {@code null}。 */
    public BookEnv resolve(HttpServletRequest request) {
        return selection(request).book();
    }

    public Selection selection(HttpServletRequest request) {
        Object cached = request.getAttribute(ATTR);
        if (cached instanceof Selection s) {
            return s;
        }
        Selection s = select(requestedCode(request));
        request.setAttribute(ATTR, s);
        return s;
    }

    /**
     * 请求显式带了 {@code ?book=} 才落 Cookie：这样之后不带参数的请求（静态资源、表单回跳、
     * 预览 iframe）都还落在同一本书上。
     */
    public void remember(HttpServletRequest request, HttpServletResponse response) {
        BookEnv book = resolve(request);
        if (book == null || isBlank(request.getParameter(BookResolver.PARAM))) {
            return;
        }
        Cookie cookie = new Cookie(BookResolver.COOKIE, book.code());
        cookie.setPath("/");
        cookie.setMaxAge(COOKIE_MAX_AGE);
        cookie.setHttpOnly(true);
        response.addCookie(cookie);
    }

    // ---------------------------------------------------------------- 内部

    /** 书单 + 当前书 + 需要提示的问题。书单也一起带上，模板的书切换器直接用，不再二次扫描。 */
    public record Selection(List<BookRef> books, BookEnv book, String notice) {
    }

    private Selection select(String requested) {
        List<BookRef> books = catalog.all();
        if (books.isEmpty()) {
            return new Selection(List.of(), null, null);
        }
        BookRef target = null;
        String notice = null;
        for (BookRef b : books) {
            if (b.code().equals(requested)) {
                target = b;
                break;
            }
        }
        if (target == null && !isBlank(requested)) {
            notice = "没有这本书：" + requested + "，已切回 " + books.get(0).code();
        }
        if (target == null) {
            target = books.get(0);
        }
        return new Selection(books, resolver.resolve(target.code()), notice);
    }

    private static String requestedCode(HttpServletRequest request) {
        String param = request.getParameter(BookResolver.PARAM);
        if (!isBlank(param)) {
            return param.strip();
        }
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie c : cookies) {
                if (BookResolver.COOKIE.equals(c.getName()) && !isBlank(c.getValue())) {
                    return c.getValue().strip();
                }
            }
        }
        return null;
    }

    private static boolean isBlank(String v) {
        return v == null || v.isBlank();
    }
}

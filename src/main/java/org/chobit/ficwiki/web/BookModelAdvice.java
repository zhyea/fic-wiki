package org.chobit.ficwiki.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.chobit.ficwiki.book.BookEnv;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/**
 * 给 studio 的每个页面注入「当前书」与书单。
 *
 * <p>放 Advice 而不是各控制器各写一遍，是因为书切换器出现在每个页头：书名、可选项、切换后的
 * Cookie 都得一致。控制器要写数据时自己调 {@link CurrentBook#resolve}，与这里读到的是同一份
 * （同一请求内已缓存）。
 */
@ControllerAdvice(assignableTypes = {StudioController.class, PreviewController.class,
        WorkbenchController.class, WorkspaceController.class, BookZoneController.class})
public class BookModelAdvice {

    private final CurrentBook currentBook;

    public BookModelAdvice(CurrentBook currentBook) {
        this.currentBook = currentBook;
    }

    @ModelAttribute
    public void bookContext(Model model, HttpServletRequest request, HttpServletResponse response) {
        currentBook.remember(request, response);
        CurrentBook.Selection selection = currentBook.selection(request);
        BookEnv book = selection.book();
        model.addAttribute("books", selection.books());
        model.addAttribute("book", book);
        model.addAttribute("bookNotice", selection.notice());
        model.addAttribute("studioTitle", book == null ? "（无书）" : book.title());
        model.addAttribute("bookMetaError", book == null ? null : book.metaError());
        // 书切换器要留在当前页：动作目标由页面路径 + 当前筛选共同决定，只带 path 就够
        model.addAttribute("currentPath", request.getRequestURI());
    }
}

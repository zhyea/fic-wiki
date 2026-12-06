package org.chobit.ficwiki.web;

import jakarta.servlet.http.HttpServletRequest;
import org.chobit.ficwiki.book.BookEnv;
import org.chobit.ficwiki.workbench.MemoryRepository;
import org.chobit.ficwiki.workbench.MemoryStoreFactory;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/**
 * 给工作台页面注入记忆存储的健康状态。
 *
 * <p>记忆库连不上时不能让页面假装「没有任何判定」—— 那会让人以为判定丢了，
 * 或者在错误的空态上重新裁一遍。这里把原因带到页面上，由模板挂一条红色告警，
 * 同时写操作会被 {@link MemoryRepository#update} 拒绝。
 *
 * <p>按书取：每本书的判定本是隔离的，健康状态也必须跟着当前书走。
 */
@ControllerAdvice(assignableTypes = WorkbenchController.class)
public class MemoryHealthAdvice {

    private final CurrentBook currentBook;
    private final MemoryStoreFactory memoryStores;

    public MemoryHealthAdvice(CurrentBook currentBook, MemoryStoreFactory memoryStores) {
        this.currentBook = currentBook;
        this.memoryStores = memoryStores;
    }

    @ModelAttribute("memoryError")
    public String memoryError(HttpServletRequest request) {
        BookEnv book = currentBook.resolve(request);
        if (book == null) {
            return null;
        }
        return memoryStores.forBook(book).healthMessage();
    }
}

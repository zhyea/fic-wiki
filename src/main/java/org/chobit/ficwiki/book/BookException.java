package org.chobit.ficwiki.book;

/**
 * 书层面的错误（找不到书、code 非法、目录冲突）。命令行据此报退出码，页面据此渲染错误条。
 */
public class BookException extends RuntimeException {

    public BookException(String message) {
        super(message);
    }
}

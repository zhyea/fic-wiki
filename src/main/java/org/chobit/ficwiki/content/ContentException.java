package org.chobit.ficwiki.content;

/**
 * 内容解析异常，携带文件与行号，便于定位到 文件:行。
 */
public class ContentException extends RuntimeException {

    private final String file;
    private final int line;

    public ContentException(String file, int line, String message) {
        super(file + ":" + line + " " + message);
        this.file = file;
        this.line = line;
    }

    public ContentException(String file, String message) {
        super(file + ": " + message);
        this.file = file;
        this.line = 0;
    }

    public String file() {
        return file;
    }

    public int line() {
        return line;
    }
}

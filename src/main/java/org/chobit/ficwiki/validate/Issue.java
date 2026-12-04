package org.chobit.ficwiki.validate;

/**
 * 一条校验问题。file 为相对路径，line 为文件内行号（0 表示不适用）。
 */
public record Issue(Severity level, String code, String file, int line, String message) {

    public static Issue error(String code, String file, int line, String message) {
        return new Issue(Severity.ERROR, code, file, line, message);
    }

    public static Issue warn(String code, String file, int line, String message) {
        return new Issue(Severity.WARN, code, file, line, message);
    }

    public static Issue info(String code, String file, int line, String message) {
        return new Issue(Severity.INFO, code, file, line, message);
    }

    public String render() {
        String loc = line > 0 ? file + ":" + line : file;
        return "[" + level + "] " + loc + "  " + code + "  " + message;
    }
}

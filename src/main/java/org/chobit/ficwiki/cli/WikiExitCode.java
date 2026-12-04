package org.chobit.ficwiki.cli;

import org.springframework.boot.ExitCodeGenerator;
import org.springframework.stereotype.Component;

/**
 * 承载进程退出码：0 通过 / 2 校验失败 / 3 渲染异常 / 64 用法错误。
 * 门禁依赖真实退出码，不可依赖日志判断。
 */
@Component
public class WikiExitCode implements ExitCodeGenerator {

    public static final int OK = 0;
    public static final int VALIDATION_FAILED = 2;
    public static final int RENDER_FAILED = 3;
    public static final int USAGE_ERROR = 64;

    private int code = OK;

    public void set(int code) {
        this.code = code;
    }

    @Override
    public int getExitCode() {
        return code;
    }
}

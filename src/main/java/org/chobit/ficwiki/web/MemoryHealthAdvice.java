package org.chobit.ficwiki.web;

import org.chobit.ficwiki.workbench.MemoryRepository;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/**
 * 给工作台页面注入记忆存储的健康状态。
 *
 * <p>记忆库连不上时不能让页面假装「没有任何判定」—— 那会让人以为判定丢了，
 * 或者在错误的空态上重新裁一遍。这里把原因带到页面上，由模板挂一条红色告警，
 * 同时写操作会被 {@link MemoryRepository#update} 拒绝。
 */
@ControllerAdvice(assignableTypes = WorkbenchController.class)
public class MemoryHealthAdvice {

    private final MemoryRepository memory;

    public MemoryHealthAdvice(MemoryRepository memory) {
        this.memory = memory;
    }

    @ModelAttribute("memoryError")
    public String memoryError() {
        return memory.healthMessage();
    }
}

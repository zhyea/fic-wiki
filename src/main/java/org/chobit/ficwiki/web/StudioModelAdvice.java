package org.chobit.ficwiki.web;

import org.chobit.ficwiki.content.NovelMetaLoader;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/**
 * 给 studio 的每个页面注入书名，避免各控制器重复 addAttribute。
 */
@ControllerAdvice(assignableTypes = {StudioController.class, SettingsController.class,
        PreviewController.class, WorkbenchController.class})
public class StudioModelAdvice {

    private final NovelMetaLoader novelMetaLoader;

    public StudioModelAdvice(NovelMetaLoader novelMetaLoader) {
        this.novelMetaLoader = novelMetaLoader;
    }

    @ModelAttribute("studioTitle")
    public String studioTitle() {
        return novelMetaLoader.load().title();
    }
}

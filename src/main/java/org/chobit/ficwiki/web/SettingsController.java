package org.chobit.ficwiki.web;

import org.chobit.ficwiki.ai.OllamaClient;
import org.chobit.ficwiki.settings.ModelSettings;
import org.chobit.ficwiki.settings.StudioSettingsStore;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.io.IOException;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 模型配置页：读写 config/studio.yml，并探测本机 Ollama 的已安装模型列表。
 *
 * <p>保存只落盘、不做热重载 —— 当前 AI 管线（P3）尚未实现，还没有消费者；
 * 等 extract 落地后由它读取同一份配置。
 */
@Controller
public class SettingsController {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
            .withZone(ZoneId.systemDefault());

    private final StudioSettingsStore store;
    private final OllamaClient ollama;

    public SettingsController(StudioSettingsStore store, OllamaClient ollama) {
        this.store = store;
        this.ollama = ollama;
    }

    @GetMapping("/settings")
    public String settings(@RequestParam(name = "saved", required = false) String saved, Model model) {
        ModelSettings settings = store.load();
        fill(model, settings, ollama.listModels(settings.getBaseUrl()), List.of(), saved != null);
        return "settings";
    }

    @PostMapping("/settings")
    public String save(@ModelAttribute("settings") ModelSettings form, Model model) {
        List<String> errors = store.validate(form);
        if (!errors.isEmpty()) {
            fill(model, form, ollama.listModels(form.getBaseUrl()), errors, false);
            return "settings";
        }
        try {
            store.save(form);
        } catch (IOException e) {
            fill(model, form, ollama.listModels(form.getBaseUrl()),
                    List.of("写盘失败: " + e.getMessage()), false);
            return "settings";
        }
        return "redirect:/settings?saved=1";
    }

    private void fill(Model model, ModelSettings settings, OllamaClient.TagsResult tags,
                      List<String> errors, boolean saved) {
        model.addAttribute("active", "settings");
        model.addAttribute("pageTitle", "模型配置");
        model.addAttribute("settings", settings);
        model.addAttribute("tags", tags);
        model.addAttribute("errors", errors);
        model.addAttribute("saved", saved);
        model.addAttribute("configPath", store.file().toString());
        model.addAttribute("configExists", store.exists());
        model.addAttribute("configModified", store.lastModified() == null
                ? "—" : TS.format(store.lastModified()));
    }
}

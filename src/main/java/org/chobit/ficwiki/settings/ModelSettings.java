package org.chobit.ficwiki.settings;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * studio 页面可编辑的模型配置。
 *
 * <p>默认值取自 {@code application.yml} 的 {@code wiki.ollama}；页面保存后写入
 * {@code config/studio.yml}，覆盖默认值。字段名与 YAML 的 kebab-case 键一一对应。
 *
 * <p><b>为什么每个字段都挂 JsonAlias</b>：写盘用 kebab-case（给人读 YAML），
 * 页面提交用 camelCase（给 JS 用）。少了 alias，camelCase 的字段会被静默忽略、
 * 回退成字段默认值再写回去 —— 表现为「点了保存但值没变，还顺手把旧值冲掉」。
 */
public class ModelSettings {

    @JsonProperty("base-url")
    @JsonAlias("baseUrl")
    private String baseUrl = "http://127.0.0.1:11434";

    @JsonProperty("model")
    private String model = "gpt-oss:20b";

    @JsonProperty("num-ctx")
    @JsonAlias("numCtx")
    private int numCtx = 8192;

    @JsonProperty("temperature")
    private double temperature = 0.1;

    @JsonProperty("num-predict")
    @JsonAlias("numPredict")
    private int numPredict = 2000;

    /** 每块正文字数。太小浪费调用次数，太大撑爆 num_ctx 并拖慢单块。 */
    @JsonProperty("chunk-chars")
    @JsonAlias("chunkChars")
    private int chunkChars = 1800;

    @JsonProperty("keep-alive")
    @JsonAlias("keepAlive")
    private String keepAlive = "20m";

    @JsonProperty("timeout-seconds")
    @JsonAlias("timeoutSeconds")
    private int timeoutSeconds = 900;

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getModel() {
        return model;
    }

    public void setModel(String model) {
        this.model = model;
    }

    public int getNumCtx() {
        return numCtx;
    }

    public void setNumCtx(int numCtx) {
        this.numCtx = numCtx;
    }

    public double getTemperature() {
        return temperature;
    }

    public void setTemperature(double temperature) {
        this.temperature = temperature;
    }

    public int getNumPredict() {
        return numPredict;
    }

    public void setNumPredict(int numPredict) {
        this.numPredict = numPredict;
    }

    public int getChunkChars() {
        return chunkChars;
    }

    public void setChunkChars(int chunkChars) {
        this.chunkChars = chunkChars;
    }

    public String getKeepAlive() {
        return keepAlive;
    }

    public void setKeepAlive(String keepAlive) {
        this.keepAlive = keepAlive;
    }

    public int getTimeoutSeconds() {
        return timeoutSeconds;
    }

    public void setTimeoutSeconds(int timeoutSeconds) {
        this.timeoutSeconds = timeoutSeconds;
    }

    /** 供页面展示的单行摘要，如 {@code gpt-oss:20b @ http://127.0.0.1:11434}。 */
    public String getSummary() {
        return model + " @ " + baseUrl;
    }
}

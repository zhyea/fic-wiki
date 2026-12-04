package org.chobit.ficwiki.settings;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * studio 页面可编辑的模型配置。
 *
 * <p>默认值取自 {@code application.yml} 的 {@code wiki.ollama}；页面保存后写入
 * {@code config/studio.yml}，覆盖默认值。字段名与 YAML 的 kebab-case 键一一对应。
 */
public class ModelSettings {

    @JsonProperty("base-url")
    private String baseUrl = "http://127.0.0.1:11434";

    @JsonProperty("model")
    private String model = "qwen3.8:27b";

    @JsonProperty("num-ctx")
    private int numCtx = 8192;

    @JsonProperty("temperature")
    private double temperature = 0.1;

    @JsonProperty("num-predict")
    private int numPredict = 2000;

    @JsonProperty("keep-alive")
    private String keepAlive = "20m";

    @JsonProperty("timeout-seconds")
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

    /** 供页面展示的单行摘要，如 {@code qwen3.8:27b @ http://127.0.0.1:11434}。 */
    public String getSummary() {
        return model + " @ " + baseUrl;
    }
}

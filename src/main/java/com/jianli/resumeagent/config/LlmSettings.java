package com.jianli.resumeagent.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class LlmSettings {

    private final String apiKey;
    private final String baseUrl;
    private final String model;

    public LlmSettings(
            @Value("${spring.ai.openai.api-key:}") String apiKey,
            @Value("${spring.ai.openai.base-url:https://api.openai.com}") String baseUrl,
            @Value("${spring.ai.openai.chat.options.model:gpt-4o-mini}") String model) {
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim();
        this.model = model == null ? "" : model.trim();
    }

    public String getApiKey() {
        return apiKey;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public String getModel() {
        return model;
    }

    public boolean isConfigured() {
        if (apiKey.isBlank()) {
            return false;
        }
        String lower = apiKey.toLowerCase();
        return !lower.contains("placeholder")
                && !lower.equals("sk-xxx")
                && !lower.equals("sk-your-key")
                && !lower.equals("sk-your-kimi-key")
                && !lower.equals("your-key")
                && !lower.equals("changeme");
    }

    public String configHint() {
        return "请配置 Kimi（Moonshot）后重启：\n"
                + "1) 打开 https://platform.moonshot.cn/console/api-keys 创建 Key\n"
                + "2) 在项目根目录 .env 写入：\n"
                + "   LLM_API_KEY=sk-你的Kimi密钥\n"
                + "   LLM_BASE_URL=https://api.moonshot.cn\n"
                + "   LLM_MODEL=kimi-k3\n"
                + "3) 执行: source .env && ./run.sh\n"
                + "当前 base-url=" + baseUrl + "，model=" + model;
    }
}

package com.jianli.resumeagent.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 可热更新的 LLM 配置：改 .env 后调用 reload，无需改代码。
 * 拦截器按当前模型自动适配 thinking / temperature。
 */
@Component
public class ReloadableLlmConfig {

    private static final Logger log = LoggerFactory.getLogger(ReloadableLlmConfig.class);

    public enum ThinkingMode {
        AUTO, ENABLED, DISABLED, OMIT
    }

    public record Snapshot(
            String apiKey,
            String baseUrl,
            String model,
            ThinkingMode thinkingMode,
            Double temperature,
            Double topP,
            String profile
    ) {
    }

    private final AtomicReference<Snapshot> snapshot;
    private final Path envFile;

    public ReloadableLlmConfig(
            @org.springframework.beans.factory.annotation.Value("${spring.ai.openai.api-key:}") String apiKey,
            @org.springframework.beans.factory.annotation.Value("${spring.ai.openai.base-url:https://api.moonshot.cn}") String baseUrl,
            @org.springframework.beans.factory.annotation.Value("${spring.ai.openai.chat.options.model:kimi-k2.7-code-highspeed}") String model,
            @org.springframework.beans.factory.annotation.Value("${app.llm.thinking-mode:auto}") String thinkingMode,
            @org.springframework.beans.factory.annotation.Value("${app.llm.temperature:}") String temperature,
            @org.springframework.beans.factory.annotation.Value("${app.llm.top-p:}") String topP) {
        this.envFile = Path.of(System.getProperty("user.dir"), ".env").toAbsolutePath().normalize();
        this.snapshot = new AtomicReference<>(build(
                apiKey, baseUrl, model, thinkingMode, parseDouble(temperature), parseDouble(topP)));
        log.info("[LLM-CFG] init model={} thinkingMode={} temperature={} topP={} profile={}",
                snapshot.get().model(), snapshot.get().thinkingMode(),
                snapshot.get().temperature(), snapshot.get().topP(), snapshot.get().profile());
    }

    public Snapshot current() {
        return snapshot.get();
    }

    /** 从项目根目录 .env 重新加载模型等配置 */
    public synchronized Snapshot reload() {
        Map<String, String> env = readDotEnv(envFile);
        Snapshot prev = snapshot.get();
        String apiKey = firstNonBlank(env.get("LLM_API_KEY"), System.getenv("LLM_API_KEY"), prev.apiKey());
        String baseUrl = firstNonBlank(env.get("LLM_BASE_URL"), System.getenv("LLM_BASE_URL"), prev.baseUrl());
        String model = firstNonBlank(env.get("LLM_MODEL"), System.getenv("LLM_MODEL"), prev.model());
        String thinking = firstNonBlank(env.get("LLM_THINKING_MODE"), System.getenv("LLM_THINKING_MODE"),
                prev.thinkingMode().name().toLowerCase(Locale.ROOT));
        Double temperature = parseDouble(firstNonBlank(env.get("LLM_TEMPERATURE"), System.getenv("LLM_TEMPERATURE"),
                prev.temperature() == null ? "" : String.valueOf(prev.temperature())));
        Double topP = parseDouble(firstNonBlank(env.get("LLM_TOP_P"), System.getenv("LLM_TOP_P"),
                prev.topP() == null ? "" : String.valueOf(prev.topP())));

        // 空字符串表示「交给自动策略」
        if (env.containsKey("LLM_TEMPERATURE") && isBlank(env.get("LLM_TEMPERATURE"))) {
            temperature = null;
        }
        if (env.containsKey("LLM_TOP_P") && isBlank(env.get("LLM_TOP_P"))) {
            topP = null;
        }

        Snapshot next = build(apiKey, baseUrl, model, thinking, temperature, topP);
        snapshot.set(next);
        log.info("[LLM-CFG] reloaded from {} model={} thinkingMode={} temperature={} topP={} profile={}",
                envFile, next.model(), next.thinkingMode(), next.temperature(), next.topP(), next.profile());
        return next;
    }

    public static String detectProfile(String model) {
        String m = model == null ? "" : model.toLowerCase(Locale.ROOT);
        if (m.contains("k2.7-code") || m.contains("kimi-k2.7-code")) {
            return "k2.7-code";
        }
        if (m.startsWith("kimi-k3") || "kimi-k3".equals(m) || "k3".equals(m)) {
            return "kimi-k3";
        }
        if (m.contains("kimi-k2.6") || m.contains("k2.6")) {
            return "kimi-k2.6";
        }
        if (m.contains("kimi-k2.5") || m.contains("k2.5")) {
            return "kimi-k2.5";
        }
        if (m.contains("moonshot") || m.contains("kimi")) {
            return "moonshot-generic";
        }
        return "unknown";
    }

    private Snapshot build(String apiKey, String baseUrl, String model, String thinkingMode,
                           Double temperature, Double topP) {
        ThinkingMode mode = parseThinkingMode(thinkingMode);
        String profile = detectProfile(model);
        return new Snapshot(
                nullToEmpty(apiKey),
                nullToEmpty(baseUrl),
                nullToEmpty(model),
                mode,
                temperature,
                topP,
                profile
        );
    }

    private static ThinkingMode parseThinkingMode(String raw) {
        if (raw == null || raw.isBlank()) {
            return ThinkingMode.AUTO;
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "enabled", "on", "true", "1" -> ThinkingMode.ENABLED;
            case "disabled", "off", "false", "0" -> ThinkingMode.DISABLED;
            case "omit", "none", "default" -> ThinkingMode.OMIT;
            default -> ThinkingMode.AUTO;
        };
    }

    private static Double parseDouble(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Double.parseDouble(raw.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static Map<String, String> readDotEnv(Path path) {
        Map<String, String> map = new LinkedHashMap<>();
        if (!Files.isRegularFile(path)) {
            log.warn("[LLM-CFG] .env not found: {}", path);
            return map;
        }
        try {
            for (String line : Files.readAllLines(path, StandardCharsets.UTF_8)) {
                String t = line.trim();
                if (t.isEmpty() || t.startsWith("#")) {
                    continue;
                }
                int eq = t.indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                String key = t.substring(0, eq).trim();
                String value = t.substring(eq + 1).trim();
                if ((value.startsWith("\"") && value.endsWith("\""))
                        || (value.startsWith("'") && value.endsWith("'"))) {
                    value = value.substring(1, value.length() - 1);
                }
                map.put(key, value);
            }
        } catch (IOException ex) {
            log.warn("[LLM-CFG] read .env failed: {}", ex.getMessage());
        }
        return map;
    }

    private static String firstNonBlank(String... values) {
        if (values == null) {
            return "";
        }
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return "";
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s.trim();
    }
}

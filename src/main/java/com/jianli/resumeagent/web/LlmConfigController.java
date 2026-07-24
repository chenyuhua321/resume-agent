package com.jianli.resumeagent.web;

import com.jianli.resumeagent.config.ReloadableLlmConfig;
import com.jianli.resumeagent.util.LogText;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 查看 / 热加载 LLM 配置（改 .env 后 reload，无需重启进程）。
 */
@RestController
@RequestMapping("/api/config/llm")
public class LlmConfigController {

    private final ReloadableLlmConfig llmConfig;

    public LlmConfigController(ReloadableLlmConfig llmConfig) {
        this.llmConfig = llmConfig;
    }

    @GetMapping
    public Map<String, Object> current() {
        return toView(llmConfig.current());
    }

    @PostMapping("/reload")
    public Map<String, Object> reload() {
        return toView(llmConfig.reload());
    }

    private Map<String, Object> toView(ReloadableLlmConfig.Snapshot s) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("model", s.model());
        map.put("baseUrl", s.baseUrl());
        map.put("profile", s.profile());
        map.put("thinkingMode", s.thinkingMode().name().toLowerCase());
        map.put("temperature", s.temperature());
        map.put("topP", s.topP());
        map.put("apiKey", LogText.maskSecret(s.apiKey()));
        map.put("hint", "改项目根目录 .env 的 LLM_MODEL 后，POST /api/config/llm/reload 即可切换；也可重启 ./run.sh");
        return map;
    }
}

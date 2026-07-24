package com.jianli.resumeagent.web;

import com.jianli.resumeagent.config.ReloadableLlmConfig;
import com.jianli.resumeagent.service.JdSearchService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/health")
public class HealthController {

    private final ReloadableLlmConfig llmConfig;
    private final JdSearchService jdSearchService;

    @Value("${app.search.tavily-api-key:}")
    private String tavilyKey;

    public HealthController(ReloadableLlmConfig llmConfig, JdSearchService jdSearchService) {
        this.llmConfig = llmConfig;
        this.jdSearchService = jdSearchService;
    }

    @GetMapping
    public Map<String, Object> health() {
        ReloadableLlmConfig.Snapshot s = llmConfig.current();
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("status", "UP");
        map.put("model", s.model());
        map.put("baseUrl", s.baseUrl());
        map.put("profile", s.profile());
        map.put("thinkingMode", s.thinkingMode().name().toLowerCase());
        map.put("llmConfigured", s.apiKey() != null && !s.apiKey().isBlank()
                && !s.apiKey().toLowerCase().contains("placeholder"));
        map.put("tavilyConfigured", tavilyKey != null && !tavilyKey.isBlank());
        map.put("searchProvider", jdSearchService.currentProvider());
        return map;
    }
}

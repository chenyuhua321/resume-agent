package com.jianli.resumeagent.agent;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * 会话级进度广播：工具执行时推送到 SSE。
 */
@Component
public class AgentProgressBus {

    private final Map<String, Consumer<String>> listeners = new ConcurrentHashMap<>();

    public void bind(String sessionId, Consumer<String> listener) {
        if (sessionId != null && listener != null) {
            listeners.put(sessionId, listener);
        }
    }

    public void unbind(String sessionId) {
        if (sessionId != null) {
            listeners.remove(sessionId);
        }
    }

    public void publish(String sessionId, String status) {
        if (sessionId == null || status == null || status.isBlank()) {
            return;
        }
        Consumer<String> listener = listeners.get(sessionId);
        if (listener != null) {
            try {
                listener.accept(status);
            } catch (Exception ignored) {
                // SSE 可能已关闭
            }
        }
    }
}

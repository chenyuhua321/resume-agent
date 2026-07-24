package com.jianli.resumeagent.memory;

import com.jianli.resumeagent.domain.SessionState;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class SessionStore {

    private final Map<String, SessionState> sessions = new ConcurrentHashMap<>();

    public SessionState create() {
        String id = UUID.randomUUID().toString().replace("-", "");
        SessionState state = new SessionState(id);
        sessions.put(id, state);
        return state;
    }

    public Optional<SessionState> find(String sessionId) {
        return Optional.ofNullable(sessions.get(sessionId));
    }

    public SessionState require(String sessionId) {
        return find(sessionId).orElseThrow(() ->
                new IllegalArgumentException("会话不存在: " + sessionId));
    }
}

package com.jianli.resumeagent.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jianli.resumeagent.config.AppProperties;
import com.jianli.resumeagent.config.LlmSettings;
import com.jianli.resumeagent.domain.SessionState;
import com.jianli.resumeagent.memory.SessionStore;
import com.jianli.resumeagent.tools.ResumeAgentTools;
import com.jianli.resumeagent.util.LlmApiError;
import com.jianli.resumeagent.util.LogText;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.util.StreamUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class ResumeAgentOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(ResumeAgentOrchestrator.class);

    private final ChatClient chatClient;
    private final SessionStore sessionStore;
    private final ResumeAgentTools tools;
    private final AppProperties appProperties;
    private final ObjectMapper objectMapper;
    private final LlmSettings llmSettings;
    private final OfflineChatService offlineChatService;
    private final AgentProgressBus progressBus;
    private final String systemPromptTemplate;
    private final ExecutorService executor = Executors.newCachedThreadPool();

    public ResumeAgentOrchestrator(ChatClient.Builder chatClientBuilder,
                                   SessionStore sessionStore,
                                   ResumeAgentTools tools,
                                   AppProperties appProperties,
                                   ObjectMapper objectMapper,
                                   LlmSettings llmSettings,
                                   OfflineChatService offlineChatService,
                                   AgentProgressBus progressBus) {
        this.sessionStore = sessionStore;
        this.tools = tools;
        this.appProperties = appProperties;
        this.objectMapper = objectMapper;
        this.llmSettings = llmSettings;
        this.offlineChatService = offlineChatService;
        this.progressBus = progressBus;
        this.systemPromptTemplate = loadPrompt();

        ToolCallbackProvider toolCallbacks = MethodToolCallbackProvider.builder()
                .toolObjects(tools)
                .build();
        this.chatClient = chatClientBuilder
                .defaultToolCallbacks(toolCallbacks)
                .build();
    }

    public String chat(String sessionId, String userMessage) {
        MDC.put("sessionId", sessionId);
        SessionState state = sessionStore.require(sessionId);
        state.addMessage("user", userMessage);
        tools.bindSession(sessionId);
        MaxRoundsToolExecutionEligibilityPredicate.begin(appProperties.getAgent().getMaxToolRounds());
        try {
            log.info("[AGENT] chat sync userMsg={} maxToolRounds={}",
                    LogText.preview(userMessage, 500),
                    appProperties.getAgent().getMaxToolRounds());
            String reply = doChat(state, userMessage);
            reply = appendLimitNoteIfNeeded(reply);
            log.info("[AGENT] chat sync replyChars={} toolRounds={} preview={}",
                    reply == null ? 0 : reply.length(),
                    MaxRoundsToolExecutionEligibilityPredicate.currentRound(),
                    LogText.preview(reply, 500));
            state.addMessage("assistant", reply);
            return reply;
        } catch (Exception ex) {
            log.error("[AGENT] chat failed session={}", sessionId, ex);
            String fallback = friendlyError(ex);
            state.addMessage("assistant", fallback);
            return fallback;
        } finally {
            MaxRoundsToolExecutionEligibilityPredicate.clear();
            tools.clearSession();
            MDC.remove("sessionId");
        }
    }

    public SseEmitter chatStream(String sessionId, String userMessage) {
        SseEmitter emitter = new SseEmitter(300_000L);
        AtomicBoolean done = new AtomicBoolean(false);
        emitter.onCompletion(() -> {
            done.set(true);
            log.info("[AGENT] sse completed session={}", sessionId);
        });
        emitter.onTimeout(() -> {
            done.set(true);
            log.warn("[AGENT] sse timeout session={}", sessionId);
        });
        emitter.onError(e -> {
            done.set(true);
            log.warn("[AGENT] sse error session={}: {}", sessionId, e.toString());
        });

        executor.execute(() -> {
            MDC.put("sessionId", sessionId);
            tools.bindSession(sessionId);
            MaxRoundsToolExecutionEligibilityPredicate.begin(appProperties.getAgent().getMaxToolRounds());
            progressBus.bind(sessionId, status -> {
                if (done.get()) return;
                try {
                    sendEvent(emitter, "status", Map.of("status", status));
                } catch (Exception ex) {
                    log.debug("[AGENT] status push failed: {}", ex.toString());
                }
            });
            SessionState state = sessionStore.require(sessionId);
            state.addMessage("user", userMessage);
            StringBuilder full = new StringBuilder();
            long start = System.currentTimeMillis();
            try {
                sendEvent(emitter, "status", Map.of("status",
                        "正在思考…（工具上限 " + appProperties.getAgent().getMaxToolRounds() + " 轮）"));
                log.info("[AGENT] stream start history={} phase={} hasUpload={} projects={} maxToolRounds={} userMsg={}",
                        state.getMessages().size(),
                        state.getPhase(),
                        state.getUploadedRawText() != null && !state.getUploadedRawText().isBlank(),
                        state.getProfile() != null && state.getProfile().getProjects() != null
                                ? state.getProfile().getProjects().size() : 0,
                        appProperties.getAgent().getMaxToolRounds(),
                        LogText.preview(userMessage, 500));
                if (!llmSettings.isConfigured()) {
                    log.warn("[AGENT] LLM not configured, offline mode. hint={}", llmSettings.configHint());
                    String reply = offlineChatService.reply(state, userMessage);
                    streamText(emitter, reply, full, done);
                } else {
                    streamFromLlm(emitter, state, userMessage, full, done);
                }

                String finalReply = full.toString();
                if (finalReply.isBlank() && MaxRoundsToolExecutionEligibilityPredicate.wasLimitHit()) {
                    finalReply = "已达最大工具轮次（"
                            + MaxRoundsToolExecutionEligibilityPredicate.configuredLimit()
                            + "），本轮停止。请根据已有结果继续，或缩小任务后再试。";
                    full.setLength(0);
                    streamText(emitter, finalReply, full, done);
                    finalReply = full.toString();
                }
                state.addMessage("assistant", finalReply);
                log.info("[AGENT] stream done costMs={} replyChars={} toolRounds={} limitHit={} preview={}",
                        System.currentTimeMillis() - start,
                        finalReply.length(),
                        MaxRoundsToolExecutionEligibilityPredicate.currentRound(),
                        MaxRoundsToolExecutionEligibilityPredicate.wasLimitHit(),
                        LogText.preview(finalReply, 800));
                sendEvent(emitter, "done", Map.of(
                        "done", true,
                        "toolRounds", MaxRoundsToolExecutionEligibilityPredicate.currentRound(),
                        "maxToolRounds", appProperties.getAgent().getMaxToolRounds(),
                        "toolRoundLimitHit", MaxRoundsToolExecutionEligibilityPredicate.wasLimitHit(),
                        "session", Map.of(
                                "phase", state.getPhase(),
                                "pdfReady", state.isPdfReady(),
                                "exportReady", state.isPdfReady() || state.getDraft() != null || hasProfile(state)
                        )
                ));
                if (!done.get()) {
                    emitter.complete();
                }
            } catch (Exception ex) {
                log.error("[AGENT] stream failed session={} costMs={}", sessionId, System.currentTimeMillis() - start, ex);
                try {
                    String fallback = friendlyError(ex);
                    if (full.isEmpty()) {
                        state.addMessage("assistant", fallback);
                        sendEvent(emitter, "delta", Map.of("delta", fallback));
                    }
                    sendEvent(emitter, "done", Map.of("done", true, "error", true));
                    emitter.complete();
                } catch (Exception completeEx) {
                    log.warn("[AGENT] sse complete after error failed: {}", completeEx.toString());
                    try {
                        emitter.complete();
                    } catch (Exception ignored2) {
                        // avoid 500 on already-completed emitter
                    }
                }
            } finally {
                progressBus.unbind(sessionId);
                MaxRoundsToolExecutionEligibilityPredicate.clear();
                tools.clearSession();
                MDC.remove("sessionId");
            }
        });
        return emitter;
    }

    private void streamFromLlm(SseEmitter emitter, SessionState state, String userMessage,
                               StringBuilder full, AtomicBoolean done) throws Exception {
        List<Message> messages = buildMessages(state, userMessage);
        Map<String, Object> toolCtx = Map.of(ResumeAgentTools.CTX_SESSION_ID, state.getSessionId());
        log.info("[AGENT] LLM prompt messages={} toolCtxSession={}", messages.size(), state.getSessionId());
        for (int i = 0; i < messages.size(); i++) {
            Message m = messages.get(i);
            log.debug("[AGENT] msg[{}] type={} preview={}",
                    i, m.getClass().getSimpleName(), LogText.preview(String.valueOf(m.getText()), 300));
        }
        // Kimi（含 tool calling）对 native stream 常 400，直接 call 可省一次失败请求、降低 429 风险
        boolean preferCall = llmSettings.getBaseUrl() != null
                && llmSettings.getBaseUrl().contains("moonshot");
        if (!preferCall) {
            try {
                log.info("[AGENT] trying native stream...");
                chatClient.prompt()
                        .messages(messages)
                        .toolContext(toolCtx)
                        .stream()
                        .content()
                        .doOnNext(chunk -> {
                            if (done.get() || chunk == null || chunk.isEmpty()) {
                                return;
                            }
                            full.append(chunk);
                            try {
                                sendEvent(emitter, "delta", Map.of("delta", chunk));
                            } catch (Exception ex) {
                                throw new RuntimeException(ex);
                            }
                        })
                        .doOnError(err -> log.warn("[AGENT] native stream flux error: {}", err.toString()))
                        .blockLast(java.time.Duration.ofMinutes(4));
                log.info("[AGENT] native stream finished chars={}", full.length());
                if (!full.isEmpty()) {
                    return;
                }
            } catch (Exception streamEx) {
                log.warn("[AGENT] native stream unavailable, fallback to call+fakeStream: {}", streamEx.toString());
                full.setLength(0);
            }
        } else {
            log.info("[AGENT] skip native stream for moonshot, use call()+status progress");
            sendEvent(emitter, "status", Map.of("status", "正在调用模型与工具…"));
        }

        String reply;
        try {
            reply = chatClient.prompt()
                    .messages(messages)
                    .toolContext(toolCtx)
                    .call()
                    .content();
            log.info("[AGENT] call() replyChars={} preview={}",
                    reply == null ? 0 : reply.length(), LogText.preview(reply, 800));
        } catch (Exception ex) {
            log.warn("[AGENT] call() failed, offline fallback", ex);
            LlmApiError.Detail detail = LlmApiError.fromThrowable(ex);
            // 也尝试从异常消息里解析 RestClient 带出来的 JSON
            String exText = String.valueOf(ex);
            if (detail.type().isBlank() && exText.contains("{")) {
                int brace = exText.indexOf('{');
                detail = LlmApiError.parse(
                        detail.status() > 0 ? detail.status() : 429,
                        exText.substring(brace).getBytes(java.nio.charset.StandardCharsets.UTF_8),
                        "");
            }
            if (detail.isRateLimit() || exText.contains("429")) {
                log.warn("[AGENT] 429 detail: {}", detail.summary());
                reply = "模型返回 429。\n"
                        + "- error.type: " + (detail.type().isBlank() ? "未知" : detail.type()) + "\n"
                        + "- error.code: " + (detail.code().isBlank() ? "-" : detail.code()) + "\n"
                        + "- message: " + (detail.message().isBlank() ? ex.getMessage() : detail.message()) + "\n"
                        + "- 说明: " + detail.userHint();
            } else {
                reply = offlineChatService.reply(state, userMessage);
            }
        }
        if (reply == null || reply.isBlank()) {
            if (MaxRoundsToolExecutionEligibilityPredicate.wasLimitHit()) {
                reply = "已达最大工具轮次（"
                        + MaxRoundsToolExecutionEligibilityPredicate.configuredLimit()
                        + "），本轮停止继续调用。请根据已有结果继续，或缩小任务后再试。";
            } else {
                reply = "已收到。你可以直接拖拽上传简历，或告诉我目标岗位，我来联网匹配并优化。";
            }
        } else {
            reply = appendLimitNoteIfNeeded(reply);
        }
        streamText(emitter, reply, full, done);
    }

    private String appendLimitNoteIfNeeded(String reply) {
        if (!MaxRoundsToolExecutionEligibilityPredicate.wasLimitHit()) {
            return reply;
        }
        if (reply != null && reply.contains("已达最大工具轮次")) {
            return reply;
        }
        return (reply == null ? "" : reply)
                + "\n\n（已达最大工具轮次 "
                + MaxRoundsToolExecutionEligibilityPredicate.configuredLimit()
                + "，已停止继续调用模型/工具。）";
    }

    private void streamText(SseEmitter emitter, String reply, StringBuilder full, AtomicBoolean done) throws Exception {
        int chunkSize = 4;
        for (int i = 0; i < reply.length() && !done.get(); i += chunkSize) {
            String chunk = reply.substring(i, Math.min(i + chunkSize, reply.length()));
            full.append(chunk);
            sendEvent(emitter, "delta", Map.of("delta", chunk));
            Thread.sleep(10);
        }
    }

    private void sendEvent(SseEmitter emitter, String name, Object payload) throws Exception {
        // 单行 JSON，避免 SSE 多行 data 导致前端/代理解析失败
        String json = objectMapper.writeValueAsString(payload);
        emitter.send(SseEmitter.event().name(name).data(json));
    }

    private boolean hasProfile(SessionState state) {
        return state.getProfile() != null && (
                state.getProfile().getFullName() != null
                        || (state.getProfile().getWorkExperiences() != null && !state.getProfile().getWorkExperiences().isEmpty())
        );
    }

    private String doChat(SessionState state, String userMessage) {
        if (!llmSettings.isConfigured()) {
            return offlineChatService.reply(state, userMessage);
        }
        try {
            String reply = chatClient.prompt()
                    .messages(buildMessages(state, userMessage))
                    .toolContext(Map.of(ResumeAgentTools.CTX_SESSION_ID, state.getSessionId()))
                    .call()
                    .content();
            if (reply == null || reply.isBlank()) {
                return "已收到。你可以直接拖拽上传简历，或告诉我目标岗位。";
            }
            return reply;
        } catch (Exception ex) {
            log.warn("LLM call failed, fallback to offline mode: {}", ex.getMessage());
            return offlineChatService.reply(state, userMessage);
        }
    }

    private String friendlyError(Exception ex) {
        String raw = ex.getMessage() == null ? "未知错误" : ex.getMessage();
        if (raw.toLowerCase().contains("timeout")) {
            return "模型响应超时，请再试一次。";
        }
        return "刚才出错了：" + raw + "。你可以换种说法再试，或直接上传简历。";
    }

    private List<Message> buildMessages(SessionState state, String userMessage) {
        List<Message> messages = new ArrayList<>();
        messages.add(new SystemMessage(buildSystemPrompt(state)));

        List<SessionState.ChatMessage> history = state.getMessages();
        int max = Math.max(2, appProperties.getAgent().getMaxHistory());
        int endExclusive = Math.max(0, history.size() - 1);
        int start = Math.max(0, endExclusive - max);
        for (int i = start; i < endExclusive; i++) {
            SessionState.ChatMessage msg = history.get(i);
            if ("user".equalsIgnoreCase(msg.getRole())) {
                messages.add(new UserMessage(msg.getContent()));
            } else if ("assistant".equalsIgnoreCase(msg.getRole())) {
                messages.add(new AssistantMessage(msg.getContent()));
            }
        }
        messages.add(new UserMessage(userMessage));
        return messages;
    }

    private String buildSystemPrompt(SessionState state) {
        try {
            Map<String, Object> snap = new LinkedHashMap<>();
            snap.put("phase", state.getPhase());
            snap.put("uploadedFileName", state.getUploadedFileName());
            snap.put("hasUploadedText", state.getUploadedRawText() != null && !state.getUploadedRawText().isBlank());
            snap.put("uploadedChars", state.getUploadedRawText() == null ? 0 : state.getUploadedRawText().length());
            snap.put("profile", state.getProfile());
            snap.put("parseDegraded", state.getProfile() != null && Boolean.TRUE.equals(state.getProfile().getDegraded()));
            snap.put("parseNote", state.getProfile() == null ? null : state.getProfile().getParseNote());
            snap.put("hasTargetJd", state.getTargetJd() != null);
            snap.put("jdRealBody", state.getTargetJd() == null ? null : state.getTargetJd().getRealJdBody());
            snap.put("jdCredibility", state.getTargetJd() == null ? null : state.getTargetJd().getCredibilityNote());
            snap.put("benchmarkCount", state.getBenchmarkJds() == null ? 0 : state.getBenchmarkJds().size());
            snap.put("gapSummary", state.getGapReport() == null ? null : state.getGapReport().getSummary());
            snap.put("gapDegraded", state.getGapReport() != null && state.getGapReport().isDegraded());
            snap.put("missingCount", state.getGapReport() == null ? 0 : state.getGapReport().getMissingCount());
            snap.put("exportReady", state.isPdfReady());
            snap.put("resumeTemplate", state.getResumeTemplate());
            snap.put("preferOriginalLayout", state.isPreferOriginalLayout());
            snap.put("hasStyleTemplate", state.getTemplateStoredPath() != null && !state.getTemplateStoredPath().isBlank());
            snap.put("templateFileName", state.getTemplateFileName());
            snap.put("exportSectionOrder", state.getExportSectionOrder());
            snap.put("userEdited", state.isUserEdited());
            snap.put("hasOriginalProfile", state.getOriginalProfile() != null);
            snap.put("sessionId", state.getSessionId());
            if (state.getScreeningReport() != null) {
                snap.put("screeningScore", state.getScreeningReport().getScore());
                snap.put("screeningVerdict", state.getScreeningReport().getVerdict());
            }
            String snapshot = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(snap);
            return systemPromptTemplate.replace("{{SESSION_SNAPSHOT}}", snapshot);
        } catch (Exception ex) {
            return systemPromptTemplate.replace("{{SESSION_SNAPSHOT}}", "{\"phase\":\"" + state.getPhase() + "\"}");
        }
    }

    private String loadPrompt() {
        try {
            ClassPathResource resource = new ClassPathResource("prompts/system-agent.txt");
            return StreamUtils.copyToString(resource.getInputStream(), StandardCharsets.UTF_8);
        } catch (Exception ex) {
            return "你是简历 Agent。少追问，多用工具。当前会话：{{SESSION_SNAPSHOT}}";
        }
    }
}

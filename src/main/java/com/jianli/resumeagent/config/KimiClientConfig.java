package com.jianli.resumeagent.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jianli.resumeagent.util.LlmApiError;
import com.jianli.resumeagent.util.LogText;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.web.client.RestClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.util.StreamUtils;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * 1) 按当前模型自动适配 thinking / temperature（支持随意换 LLM_MODEL）
 * 2) 记录发往 LLM 的 HTTP 请求/响应摘要
 */
@Configuration
public class KimiClientConfig {

    private static final Logger log = LoggerFactory.getLogger(KimiClientConfig.class);

    @Bean
    RestClientCustomizer kimiThinkingDisabledCustomizer(ObjectMapper objectMapper,
                                                        ObjectProvider<ReloadableLlmConfig> llmConfig) {
        return builder -> builder.requestInterceptor(new LlmHttpInterceptor(objectMapper, llmConfig));
    }

    static final class LlmHttpInterceptor implements ClientHttpRequestInterceptor {
        private final ObjectMapper objectMapper;
        private final ObjectProvider<ReloadableLlmConfig> llmConfig;

        LlmHttpInterceptor(ObjectMapper objectMapper, ObjectProvider<ReloadableLlmConfig> llmConfig) {
            this.objectMapper = objectMapper;
            this.llmConfig = llmConfig;
        }

        @Override
        public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
                throws IOException {
            byte[] outbound = body == null ? new byte[0] : body;
            String path = request.getURI().getPath() == null ? "" : request.getURI().getPath();
            String host = request.getURI().getHost() == null ? "" : request.getURI().getHost();
            boolean chatCompletions = path.contains("/chat/completions");

            if (chatCompletions && outbound.length > 0) {
                int originalLen = outbound.length;
                outbound = maybePatchRequest(host, outbound);
                if (outbound.length != originalLen
                        || request.getHeaders().containsKey(HttpHeaders.CONTENT_LENGTH)) {
                    request.getHeaders().setContentLength(outbound.length);
                    log.debug("[LLM-HTTP] content-length {} -> {}", originalLen, outbound.length);
                }
                logRequest(request, outbound);
            } else if (chatCompletions) {
                log.info("[LLM-HTTP] >> {} {} (empty body)", request.getMethod(), request.getURI());
            }

            long start = System.currentTimeMillis();
            int attempts = chatCompletions ? 3 : 1;
            IOException lastIo = null;
            for (int attempt = 1; attempt <= attempts; attempt++) {
                try {
                    ClientHttpResponse response = execution.execute(request, outbound);
                    int status = response.getStatusCode().value();
                    String retryAfter = response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER);
                    byte[] responseBody = readBodySafely(response);
                    long cost = System.currentTimeMillis() - start;

                    LlmApiError.Detail errDetail = null;
                    if (chatCompletions && (status == 429 || status >= 400)) {
                        errDetail = LlmApiError.parse(status, responseBody, retryAfter);
                        log.warn("[LLM-HTTP] << ERROR status={} attempt={}/{} costMs={} type={} code={} message={} retryAfter={} raw={}",
                                status,
                                attempt,
                                attempts,
                                cost,
                                blankDash(errDetail.type()),
                                blankDash(errDetail.code()),
                                blankDash(errDetail.message()),
                                blankDash(errDetail.retryAfter()),
                                LogText.preview(errDetail.raw(), 1500));
                    } else if (chatCompletions) {
                        logResponse(request, response, responseBody, cost);
                    }

                    if (chatCompletions && status == 429 && attempt < attempts) {
                        long sleepMs = resolveBackoffMs(retryAfter, attempt);
                        log.warn("[LLM-HTTP] 429 {} — retry {}/{} after {}ms",
                                errDetail == null ? "rate_limit" : errDetail.summary(),
                                attempt, attempts, sleepMs);
                        response.close();
                        sleepQuietly(sleepMs);
                        continue;
                    }
                    return new BufferingClientHttpResponse(response, responseBody);
                } catch (IOException ex) {
                    lastIo = ex;
                    long cost = System.currentTimeMillis() - start;
                    LlmApiError.Detail detail = LlmApiError.fromThrowable(ex);
                    boolean rateLimited = detail.isRateLimit()
                            || (ex.getMessage() != null && ex.getMessage().contains("429"));
                    if (chatCompletions) {
                        log.warn("[LLM-HTTP] << IOException attempt={}/{} costMs={} statusHint={} type={} code={} message={}",
                                attempt,
                                attempts,
                                cost,
                                detail.status(),
                                blankDash(detail.type()),
                                blankDash(detail.code()),
                                blankDash(detail.message().isBlank() ? ex.getMessage() : detail.message()));
                    }
                    if (chatCompletions && rateLimited && attempt < attempts) {
                        long sleepMs = 800L * attempt;
                        log.warn("[LLM-HTTP] 429 via IOException ({}) — retry after {}ms",
                                detail.summary(), sleepMs);
                        sleepQuietly(sleepMs);
                        continue;
                    }
                    throw ex;
                }
            }
            if (lastIo != null) {
                throw lastIo;
            }
            throw new IOException("LLM request failed after retries");
        }

        private byte[] readBodySafely(ClientHttpResponse response) {
            try {
                return StreamUtils.copyToByteArray(response.getBody());
            } catch (IOException ex) {
                log.warn("[LLM-HTTP] read body failed: {}", ex.getMessage());
                return new byte[0];
            }
        }

        private static long resolveBackoffMs(String retryAfter, int attempt) {
            if (retryAfter != null && !retryAfter.isBlank()) {
                try {
                    return Math.max(500L, Long.parseLong(retryAfter.trim()) * 1000L);
                } catch (NumberFormatException ignored) {
                }
            }
            return 800L * attempt;
        }

        private static String blankDash(String s) {
            return s == null || s.isBlank() ? "-" : s;
        }

        private static void sleepQuietly(long ms) {
            try {
                Thread.sleep(ms);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
        }

        private byte[] maybePatchRequest(String host, byte[] body) {
            boolean kimiChat = host.contains("moonshot") || host.contains("kimi.ai");
            if (!kimiChat) {
                return body;
            }
            try {
                JsonNode root = objectMapper.readTree(body);
                if (!(root instanceof ObjectNode objectNode)) {
                    return body;
                }

                ReloadableLlmConfig cfg = llmConfig.getIfAvailable();
                ReloadableLlmConfig.Snapshot snap = cfg == null ? null : cfg.current();

                // 用可热更新的模型覆盖请求体，改 .env + reload 即可切换
                if (snap != null && snap.model() != null && !snap.model().isBlank()) {
                    objectNode.put("model", snap.model());
                }

                String model = objectNode.path("model").asText("");
                String profile = ReloadableLlmConfig.detectProfile(model);
                ReloadableLlmConfig.ThinkingMode mode = snap == null
                        ? ReloadableLlmConfig.ThinkingMode.AUTO
                        : snap.thinkingMode();

                applyThinking(objectNode, profile, mode);
                applySampling(objectNode, profile, snap);

                log.debug("[LLM-HTTP] patch model={} profile={} thinkingMode={} temperature={} top_p={}",
                        model,
                        profile,
                        mode,
                        objectNode.path("temperature").asText("-"),
                        objectNode.path("top_p").asText("-"));
                return objectMapper.writeValueAsBytes(objectNode);
            } catch (Exception ex) {
                log.warn("[LLM-HTTP] patch kimi body failed: {}", ex.getMessage());
                return body;
            }
        }

        private void applyThinking(ObjectNode objectNode, String profile, ReloadableLlmConfig.ThinkingMode mode) {
            ReloadableLlmConfig.ThinkingMode effective = mode;
            if (effective == ReloadableLlmConfig.ThinkingMode.AUTO) {
                effective = switch (profile) {
                    case "k2.7-code" -> ReloadableLlmConfig.ThinkingMode.ENABLED;
                    case "kimi-k3", "kimi-k2.5", "kimi-k2.6" -> ReloadableLlmConfig.ThinkingMode.DISABLED;
                    // 未知模型：不强制写 thinking，避免 400
                    default -> ReloadableLlmConfig.ThinkingMode.OMIT;
                };
            }

            switch (effective) {
                case ENABLED -> {
                    ObjectNode thinking = objectMapper.createObjectNode();
                    thinking.put("type", "enabled");
                    if ("k2.7-code".equals(profile)) {
                        thinking.put("keep", "all");
                    }
                    objectNode.set("thinking", thinking);
                }
                case DISABLED -> {
                    ObjectNode thinking = objectMapper.createObjectNode();
                    thinking.put("type", "disabled");
                    objectNode.set("thinking", thinking);
                }
                case OMIT -> objectNode.remove("thinking");
                default -> {
                }
            }
        }

        private void applySampling(ObjectNode objectNode, String profile, ReloadableLlmConfig.Snapshot snap) {
            // 显式覆盖优先
            if (snap != null && snap.temperature() != null) {
                objectNode.put("temperature", snap.temperature());
            } else {
                switch (profile) {
                    case "k2.7-code" -> objectNode.put("temperature", 1.0);
                    case "kimi-k3", "kimi-k2.5", "kimi-k2.6" -> {
                        boolean thinkingDisabled = "disabled".equals(
                                objectNode.path("thinking").path("type").asText(""));
                        objectNode.put("temperature", thinkingDisabled ? 0.6 : 1.0);
                    }
                    default -> {
                        // 未知模型：去掉可能不兼容的 temperature，交给服务端默认
                        // 若 Spring 已写入 0.6/1.0，保留；仅在明显冲突时由用户 LLM_TEMPERATURE 覆盖
                    }
                }
            }

            if (snap != null && snap.topP() != null) {
                objectNode.put("top_p", snap.topP());
            } else if ("k2.7-code".equals(profile)) {
                objectNode.put("top_p", 0.95);
            }
        }

        private void logRequest(HttpRequest request, byte[] body) {
            String auth = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
            String model = "";
            String stream = "";
            int msgCount = 0;
            String userPreview = "";
            try {
                JsonNode root = objectMapper.readTree(body);
                model = root.path("model").asText("");
                stream = String.valueOf(root.path("stream").asBoolean(false));
                if (root.path("messages").isArray()) {
                    msgCount = root.path("messages").size();
                    for (JsonNode m : root.path("messages")) {
                        if ("user".equals(m.path("role").asText())) {
                            userPreview = m.path("content").asText("");
                        }
                    }
                }
            } catch (Exception ignored) {
            }
            log.info("[LLM-HTTP] >> {} {} model={} stream={} messages={} auth={} bodyChars={} lastUser={}",
                    request.getMethod(),
                    request.getURI(),
                    model,
                    stream,
                    msgCount,
                    LogText.maskSecret(auth == null ? "" : auth.replace("Bearer ", "")),
                    body.length,
                    LogText.preview(userPreview, 400));
            log.debug("[LLM-HTTP] >> body={}", LogText.preview(new String(body, StandardCharsets.UTF_8), 2000));
        }

        private void logResponse(HttpRequest request, ClientHttpResponse response, byte[] body, long cost)
                throws IOException {
            String text = new String(body, StandardCharsets.UTF_8);
            String finish = "";
            String contentPreview = "";
            String errMsg = "";
            String errType = "";
            String errCode = "";
            int toolCalls = 0;
            try {
                JsonNode root = objectMapper.readTree(body);
                JsonNode err = root.path("error");
                errMsg = err.path("message").asText("");
                errType = err.path("type").asText("");
                errCode = err.path("code").asText("");
                JsonNode choice0 = root.path("choices").isArray() && !root.path("choices").isEmpty()
                        ? root.path("choices").get(0) : null;
                if (choice0 != null) {
                    finish = choice0.path("finish_reason").asText("");
                    contentPreview = choice0.path("message").path("content").asText("");
                    if (contentPreview.isBlank()) {
                        contentPreview = choice0.path("delta").path("content").asText("");
                    }
                    JsonNode tools = choice0.path("message").path("tool_calls");
                    if (tools.isArray()) {
                        toolCalls = tools.size();
                    }
                }
            } catch (Exception ignored) {
            }
            int status = response.getStatusCode().value();
            log.info("[LLM-HTTP] << status={} costMs={} finish={} toolCalls={} errType={} errCode={} err={} content={}",
                    status,
                    cost,
                    finish,
                    toolCalls,
                    errType.isBlank() ? "-" : errType,
                    errCode.isBlank() ? "-" : errCode,
                    errMsg.isBlank() ? "-" : errMsg,
                    LogText.preview(contentPreview, 500));
            if (status == 429 || response.getStatusCode().isError() || !errMsg.isBlank()) {
                log.warn("[LLM-HTTP] << errorBody={}", LogText.preview(text, 2000));
            } else {
                log.debug("[LLM-HTTP] << body={}", LogText.preview(text, 2000));
            }
        }
    }

    static final class BufferingClientHttpResponse implements ClientHttpResponse {
        private final ClientHttpResponse delegate;
        private final byte[] body;

        BufferingClientHttpResponse(ClientHttpResponse delegate, byte[] body) {
            this.delegate = delegate;
            this.body = body;
        }

        @Override
        public InputStream getBody() {
            return new ByteArrayInputStream(body);
        }

        @Override
        public HttpHeaders getHeaders() {
            return delegate.getHeaders();
        }

        @Override
        public org.springframework.http.HttpStatusCode getStatusCode() throws IOException {
            return delegate.getStatusCode();
        }

        @Override
        public String getStatusText() throws IOException {
            return delegate.getStatusText();
        }

        @Override
        public void close() {
            delegate.close();
        }
    }
}

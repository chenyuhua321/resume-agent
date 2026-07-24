package com.jianli.resumeagent.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 解析 Moonshot / OpenAI 风格错误体，尤其是 429 的 error.type。
 */
public final class LlmApiError {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private LlmApiError() {
    }

    public record Detail(
            int status,
            String type,
            String code,
            String message,
            String retryAfter,
            String raw
    ) {
        public boolean isRateLimit() {
            return status == 429
                    || "rate_limit_reached_error".equals(type)
                    || "engine_overloaded_error".equals(type)
                    || "exceeded_current_quota_error".equals(type)
                    || (message != null && message.toLowerCase().contains("rate"));
        }

        public String summary() {
            StringBuilder sb = new StringBuilder();
            sb.append("HTTP ").append(status);
            if (type != null && !type.isBlank()) {
                sb.append(" type=").append(type);
            }
            if (code != null && !code.isBlank()) {
                sb.append(" code=").append(code);
            }
            if (message != null && !message.isBlank()) {
                sb.append(" message=").append(message);
            }
            if (retryAfter != null && !retryAfter.isBlank()) {
                sb.append(" retryAfter=").append(retryAfter);
            }
            return sb.toString();
        }

        public String userHint() {
            if ("engine_overloaded_error".equals(type)) {
                return "服务节点过载（engine_overloaded_error），与账户配额无关，请稍后重试。";
            }
            if ("exceeded_current_quota_error".equals(type)) {
                return "账户额度不足或欠费（exceeded_current_quota_error），请检查余额/账单。";
            }
            if ("rate_limit_reached_error".equals(type)) {
                String m = message == null ? "" : message.toLowerCase();
                if (m.contains("tpm") || m.contains("token")) {
                    return "触发 TPM 限制（rate_limit_reached_error），请降低频率或稍后重试。";
                }
                if (m.contains("tpd") || m.contains("daily")) {
                    return "触发 TPD 日额度限制（rate_limit_reached_error），次日恢复或升级套餐。";
                }
                if (m.contains("rpm") || m.contains("request")) {
                    return "触发 RPM 限制（rate_limit_reached_error），请稍等再试。";
                }
                if (m.contains("并发") || m.contains("concurrency") || m.contains("parallel")) {
                    return "触发并发限制（rate_limit_reached_error），请降低并发后重试。";
                }
                return "触发速率限制（rate_limit_reached_error）：" + (message == null ? "" : message);
            }
            if (status == 429) {
                return "HTTP 429：" + (message == null || message.isBlank() ? summary() : message);
            }
            return summary();
        }
    }

    public static Detail parse(int status, byte[] body, String retryAfterHeader) {
        String raw = body == null ? "" : new String(body, java.nio.charset.StandardCharsets.UTF_8);
        String type = "";
        String code = "";
        String message = "";
        try {
            if (!raw.isBlank()) {
                JsonNode root = MAPPER.readTree(raw);
                JsonNode err = root.path("error");
                if (err.isMissingNode() || err.isNull()) {
                    err = root;
                }
                type = text(err, "type");
                code = text(err, "code");
                message = text(err, "message");
                if (message.isBlank()) {
                    message = text(root, "message");
                }
            }
        } catch (Exception ignored) {
            // keep raw
        }
        return new Detail(status, type, code, message, retryAfterHeader == null ? "" : retryAfterHeader, raw);
    }

    public static Detail fromThrowable(Throwable ex) {
        if (ex == null) {
            return new Detail(0, "", "", "", "", "");
        }
        // Spring RestClient / RestTemplate 异常通常带响应体
        Throwable cur = ex;
        while (cur != null) {
            try {
                if (cur instanceof org.springframework.web.client.RestClientResponseException rcre) {
                    int status = rcre.getStatusCode().value();
                    byte[] body = rcre.getResponseBodyAsByteArray();
                    String retryAfter = rcre.getResponseHeaders() == null
                            ? ""
                            : rcre.getResponseHeaders().getFirst("Retry-After");
                    Detail d = parse(status, body, retryAfter);
                    if (d.type().isBlank() && d.message().isBlank()) {
                        d = new Detail(status, "", "", rcre.getStatusText(), retryAfter == null ? "" : retryAfter,
                                rcre.getResponseBodyAsString());
                    }
                    return d;
                }
            } catch (Exception ignored) {
                // continue walking
            }
            try {
                if (cur instanceof org.springframework.web.client.HttpStatusCodeException hsce) {
                    int status = hsce.getStatusCode().value();
                    Detail d = parse(status, hsce.getResponseBodyAsByteArray(),
                            hsce.getResponseHeaders() == null ? ""
                                    : hsce.getResponseHeaders().getFirst("Retry-After"));
                    if (d.type().isBlank() && d.message().isBlank()) {
                        d = new Detail(status, "", "", hsce.getStatusText(), "", hsce.getResponseBodyAsString());
                    }
                    return d;
                }
            } catch (Exception ignored) {
            }
            cur = cur.getCause();
        }

        String msg = ex.getMessage() == null ? "" : ex.getMessage();
        cur = ex;
        while (cur != null) {
            String m = cur.getMessage() == null ? "" : cur.getMessage();
            int brace = m.indexOf('{');
            if (brace >= 0) {
                Detail d = parse(extractStatus(m), m.substring(brace).getBytes(java.nio.charset.StandardCharsets.UTF_8), "");
                if (!d.type().isBlank() || !d.message().isBlank()) {
                    return d;
                }
            }
            cur = cur.getCause();
        }
        int status = extractStatus(msg);
        return new Detail(status > 0 ? status : (msg.contains("429") ? 429 : 0), "", "", msg, "", "");
    }

    private static int extractStatus(String msg) {
        if (msg == null) return 0;
        if (msg.contains("429")) return 429;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\b([45]\\d{2})\\b").matcher(msg);
        if (m.find()) {
            try {
                return Integer.parseInt(m.group(1));
            } catch (Exception ignored) {
            }
        }
        return 0;
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.path(field);
        return v.isMissingNode() || v.isNull() ? "" : v.asText("");
    }
}

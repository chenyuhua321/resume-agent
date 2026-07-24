package com.jianli.resumeagent.config;

import com.jianli.resumeagent.util.LogText;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingRequestWrapper;
import org.springframework.web.util.ContentCachingResponseWrapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * API 访问日志：方法、路径、状态码、耗时、请求/响应摘要。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class ApiAccessLogFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(ApiAccessLogFilter.class);

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path.startsWith("/assets/")
                || path.equals("/")
                || path.equals("/index.html")
                || path.endsWith(".js")
                || path.endsWith(".css")
                || path.endsWith(".ico")
                || path.endsWith(".map");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String rid = request.getHeader("X-Request-Id");
        if (rid == null || rid.isBlank()) {
            rid = UUID.randomUUID().toString().substring(0, 8);
        }
        MDC.put("rid", rid);
        String uri = request.getRequestURI();
        String sessionHint = extractSessionId(uri);
        if (sessionHint != null) {
            MDC.put("sessionId", sessionHint);
        }

        ContentCachingRequestWrapper req = new ContentCachingRequestWrapper(request);
        ContentCachingResponseWrapper res = new ContentCachingResponseWrapper(response);
        long start = System.currentTimeMillis();
        try {
            log.info("[HTTP] >> {} {} query={} contentType={}",
                    req.getMethod(), uri, req.getQueryString(), req.getContentType());
            filterChain.doFilter(req, res);
        } finally {
            long cost = System.currentTimeMillis() - start;
            String reqBody = bodyPreview(req.getContentAsByteArray(), req.getCharacterEncoding());
            String resBody = bodyPreview(res.getContentAsByteArray(), res.getCharacterEncoding());
            // SSE 流式响应体可能很大/不完整，只记状态
            boolean sse = res.getContentType() != null && res.getContentType().contains("text/event-stream");
            if (sse) {
                log.info("[HTTP] << {} {} status={} costMs={} reqBody={}",
                        req.getMethod(), uri, res.getStatus(), cost, reqBody);
            } else {
                log.info("[HTTP] << {} {} status={} costMs={} reqBody={} resBody={}",
                        req.getMethod(), uri, res.getStatus(), cost, reqBody,
                        LogText.preview(resBody, 500));
            }
            res.copyBodyToResponse();
            MDC.remove("rid");
            MDC.remove("sessionId");
        }
    }

    private String extractSessionId(String uri) {
        // /api/sessions/{id}/...
        String marker = "/api/sessions/";
        int i = uri.indexOf(marker);
        if (i < 0) return null;
        String rest = uri.substring(i + marker.length());
        int slash = rest.indexOf('/');
        String id = slash < 0 ? rest : rest.substring(0, slash);
        return id.isBlank() || "null".equals(id) ? null : id;
    }

    private String bodyPreview(byte[] bytes, String encoding) {
        if (bytes == null || bytes.length == 0) {
            return "";
        }
        String charset = encoding == null || encoding.isBlank() ? StandardCharsets.UTF_8.name() : encoding;
        try {
            return LogText.preview(new String(bytes, charset), 600);
        } catch (Exception ex) {
            return "(" + bytes.length + " bytes)";
        }
    }
}

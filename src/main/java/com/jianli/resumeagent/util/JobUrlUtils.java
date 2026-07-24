package com.jianli.resumeagent.util;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class JobUrlUtils {

    private static final Pattern UDDG = Pattern.compile("[?&]uddg=([^&]+)");
    private static final Pattern HTTP = Pattern.compile("https?://[^\\s\"'<>]+");

    private JobUrlUtils() {
    }

    /**
     * 把 DuckDuckGo / 各种跳转链解包成真实招聘详情 URL。
     */
    public static String unwrap(String url) {
        if (url == null || url.isBlank()) {
            return url;
        }
        String current = url.trim();
        if (current.startsWith("//")) {
            current = "https:" + current;
        } else if (current.startsWith("/l/?")) {
            current = "https://duckduckgo.com" + current;
        }
        for (int i = 0; i < 3; i++) {
            String lower = current.toLowerCase();
            if (lower.contains("duckduckgo.com/l/") || lower.contains("duckduckgo.com/y.js")) {
                Matcher m = UDDG.matcher(current);
                if (m.find()) {
                    current = URLDecoder.decode(m.group(1), StandardCharsets.UTF_8);
                    continue;
                }
            }
            break;
        }
        // 有时 snippet 里嵌了真实链接
        if (!isLikelyJobDetail(current)) {
            Matcher m = HTTP.matcher(current);
            while (m.find()) {
                String cand = m.group();
                if (isLikelyJobDetail(cand)) {
                    return cand;
                }
            }
        }
        return current;
    }

    public static boolean isLikelyJobDetail(String url) {
        if (url == null) return false;
        String u = url.toLowerCase();
        if (u.contains("duckduckgo.com")) return false;
        return (u.contains("zhipin.com") && (u.contains("job_detail") || u.contains("/job/")))
                || (u.contains("zhaopin.com") && (u.contains("jobdetail") || u.contains("/jobs/") || u.contains("/job/")))
                || (u.contains("liepin.com") && (u.contains("/job/") || u.contains("jobview")))
                || (u.contains("51job.com") && u.contains("job"));
    }

    public static boolean isJobHost(String url) {
        if (url == null) return false;
        String u = url.toLowerCase();
        return u.contains("zhipin.com") || u.contains("zhaopin.com")
                || u.contains("liepin.com") || u.contains("51job.com")
                || u.contains("boss.zhipin");
    }
}

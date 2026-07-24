package com.jianli.resumeagent.service;

import com.jianli.resumeagent.util.JobUrlUtils;
import com.jianli.resumeagent.util.LogText;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.regex.Pattern;

@Service
public class JdScrapeService {

    private static final Logger log = LoggerFactory.getLogger(JdScrapeService.class);
    private static final Pattern MULTI_SPACE = Pattern.compile("\\s{2,}");

    public ScrapeResult scrape(String url) {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException("JD URL 不能为空");
        }
        String normalized = JobUrlUtils.unwrap(url.trim());
        long start = System.currentTimeMillis();
        log.info("[SCRAPE] start url={} (raw={})", normalized, url);
        try {
            Document doc = Jsoup.connect(normalized)
                    .userAgent("Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36")
                    .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
                    .timeout(15000)
                    .followRedirects(true)
                    .get();
            String finalUrl = doc.location() != null ? doc.location() : normalized;
            String title = doc.title();
            String text = doc.body() != null ? doc.body().text() : doc.text();
            text = MULTI_SPACE.matcher(text == null ? "" : text).replaceAll(" ").trim();
            if (text.length() > 20000) {
                text = text.substring(0, 20000);
            }
            if (text.isBlank()) {
                log.warn("[SCRAPE] empty body url={} title={} costMs={}", finalUrl, title, System.currentTimeMillis() - start);
                return new ScrapeResult(finalUrl, title, "", false, "页面正文为空，请改用粘贴 JD 文本");
            }
            // 登录墙/验证码页
            String lower = text.toLowerCase();
            if ((lower.contains("登录") || lower.contains("验证码") || lower.contains("安全验证"))
                    && text.length() < 600) {
                log.warn("[SCRAPE] blocked/login wall url={} chars={}", finalUrl, text.length());
                return new ScrapeResult(finalUrl, title, text, false, "页面需登录或验证，无法抓取真实 JD，请粘贴文本");
            }
            log.info("[SCRAPE] ok url={} title={} chars={} costMs={} preview={}",
                    finalUrl, LogText.preview(title, 80), text.length(),
                    System.currentTimeMillis() - start, LogText.preview(text, 300));
            return new ScrapeResult(finalUrl, title, text, true, "已抓取页面正文");
        } catch (Exception ex) {
            log.warn("[SCRAPE] failed url={} costMs={}: {}", normalized, System.currentTimeMillis() - start, ex.toString(), ex);
            return new ScrapeResult(normalized, "", "", false, "抓取失败: " + ex.getMessage());
        }
    }

    public record ScrapeResult(String url, String title, String text, boolean success, String note) {
    }
}

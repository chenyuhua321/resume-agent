package com.jianli.resumeagent.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jianli.resumeagent.config.AppProperties;
import com.jianli.resumeagent.util.JobUrlUtils;
import com.jianli.resumeagent.util.LogText;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 联网检索：优先招聘站点（Boss/智联/猎聘/前程）定向搜索，辅以 DuckDuckGo/Bing，可选 Tavily。
 * 解包跳转 URL，优先抓取真实详情页；抓不到正文时明确标注，不把列表噪声当 JD。
 */
@Service
public class JdSearchService {

    private static final Logger log = LoggerFactory.getLogger(JdSearchService.class);

    private static final List<String> JOB_SITES = List.of(
            "zhipin.com",
            "zhaopin.com",
            "liepin.com",
            "51job.com"
    );

    private final AppProperties appProperties;
    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    private final JdScrapeService jdScrapeService;

    public JdSearchService(AppProperties appProperties,
                           RestTemplate restTemplate,
                           ObjectMapper objectMapper,
                           JdScrapeService jdScrapeService) {
        this.appProperties = appProperties;
        this.restTemplate = restTemplate;
        this.objectMapper = objectMapper;
        this.jdScrapeService = jdScrapeService;
    }

    public SearchResult searchJobRequirements(String role, String companyHints) {
        long start = System.currentTimeMillis();
        String companies = (companyHints == null || companyHints.isBlank())
                ? "字节跳动 阿里巴巴 腾讯 美团"
                : companyHints.trim();
        String roleText = role == null ? "" : role.trim();
        String baseQuery = String.format("%s %s 招聘 任职要求", companies, roleText).trim();

        log.info("[SEARCH] start role='{}' companies='{}' provider={}", roleText, companies, currentProvider());

        List<SearchHit> hits = new ArrayList<>();

        for (String site : JOB_SITES) {
            String q = roleText + " " + companies + " site:" + site + " 招聘";
            try {
                List<SearchHit> siteHits = unwrapHits(searchBing(q));
                log.info("[SEARCH] site={} bingHits={}", site, siteHits.size());
                hits.addAll(siteHits);
            } catch (Exception ex) {
                log.warn("[SEARCH] site={} bing failed: {}", site, ex.getMessage());
            }
            if (hits.size() < 8) {
                try {
                    List<SearchHit> ddg = unwrapHits(searchDuckDuckGo(roleText + " " + site + " 招聘 岗位职责"));
                    log.info("[SEARCH] site={} ddgHits={}", site, ddg.size());
                    hits.addAll(ddg);
                } catch (Exception ex) {
                    log.warn("[SEARCH] site={} ddg failed: {}", site, ex.getMessage());
                }
            }
        }

        if (hits.size() < 4) {
            try {
                List<SearchHit> ddg = unwrapHits(searchDuckDuckGo(baseQuery));
                log.info("[SEARCH] general ddgHits={}", ddg.size());
                hits.addAll(ddg);
            } catch (Exception ex) {
                log.warn("[SEARCH] DuckDuckGo failed: {}", ex.getMessage());
            }
        }
        if (hits.size() < 4) {
            try {
                List<SearchHit> bing = unwrapHits(searchBing(baseQuery + " 岗位职责"));
                log.info("[SEARCH] general bingHits={}", bing.size());
                hits.addAll(bing);
            } catch (Exception ex) {
                log.warn("[SEARCH] Bing failed: {}", ex.getMessage());
            }
        }

        if (hits.size() < 3 && appProperties.getSearch().isConfigured()) {
            try {
                List<SearchHit> tavily = unwrapHits(searchTavily(baseQuery + " site:zhipin.com OR site:zhaopin.com"));
                log.info("[SEARCH] tavilyHits={}", tavily.size());
                hits.addAll(0, tavily);
            } catch (Exception ex) {
                log.warn("[SEARCH] Tavily failed: {}", ex.getMessage());
            }
        }

        hits = preferJobSites(dedupe(hits));
        EnrichResult enrich = enrichByScraping(hits);
        hits = enrich.hits();

        String note;
        if (hits.isEmpty()) {
            log.warn("[SEARCH] empty after {}ms, fallback", System.currentTimeMillis() - start);
            note = "联网检索暂无结果。未获得真实 JD，将基于通用大厂要求继续；请粘贴完整 JD 提高精度。";
            List<SearchHit> fallback = fallbackHits(role, companies, note);
            return new SearchResult(fallback, 0, false, note);
        }

        if (enrich.scrapedBodies() > 0) {
            note = "已抓取 " + enrich.scrapedBodies() + " 条真实招聘详情正文。";
        } else {
            note = "⚠ 未能抓取真实招聘详情页（多为列表页/跳转拦截），当前仅有搜索摘要。"
                    + "请粘贴完整 JD，或提供详情页链接，否则只能按通用大厂要求推断。";
        }

        hits.add(0, new SearchHit(
                "检索来源与可信度",
                "",
                note,
                0.2,
                "meta",
                false));

        List<SearchHit> limited = hits.stream().limit(appProperties.getSearch().getMaxResults() + 4).toList();
        log.info("[SEARCH] done {}ms hits={} scrapedBodies={} hasRealJd={} note={}",
                System.currentTimeMillis() - start,
                limited.size(),
                enrich.scrapedBodies(),
                enrich.scrapedBodies() > 0,
                LogText.preview(note, 160));
        int i = 0;
        for (SearchHit h : limited) {
            log.info("[SEARCH] hit[{}] src={} score={} realBody={} title={} url={} snippet={}",
                    i++,
                    h.source(),
                    String.format("%.2f", h.score()),
                    h.realBody(),
                    LogText.preview(h.title(), 120),
                    h.url(),
                    LogText.preview(h.content(), 220));
        }
        return new SearchResult(limited, enrich.scrapedBodies(), enrich.scrapedBodies() > 0, note);
    }

    public String currentProvider() {
        return appProperties.getSearch().isConfigured()
                ? "job-sites+web+tavily"
                : "job-sites+duckduckgo+bing";
    }

    private List<SearchHit> unwrapHits(List<SearchHit> hits) {
        List<SearchHit> out = new ArrayList<>();
        for (SearchHit h : hits) {
            String url = JobUrlUtils.unwrap(h.url());
            out.add(new SearchHit(h.title(), url, h.content(), h.score(), h.source(), false));
        }
        return out;
    }

    private EnrichResult enrichByScraping(List<SearchHit> hits) {
        List<SearchHit> enriched = new ArrayList<>();
        int scraped = 0;
        // 先详情页，再普通招聘站
        List<SearchHit> ordered = new ArrayList<>();
        for (SearchHit hit : hits) {
            if (JobUrlUtils.isLikelyJobDetail(hit.url())) ordered.add(0, hit);
            else ordered.add(hit);
        }
        for (SearchHit hit : ordered) {
            enriched.add(hit);
            if (scraped >= 3) continue;
            if (hit.url() == null || hit.url().isBlank()) continue;
            if (!JobUrlUtils.isJobHost(hit.url())) continue;
            // 列表首页跳过
            String u = hit.url().toLowerCase();
            if (u.matches("https?://(www\\.)?(zhipin|zhaopin|liepin|51job)\\.com/?")
                    || u.contains("/search") || u.contains("query=") || u.contains("/c100")) {
                log.info("[SEARCH] skip list/home url={}", hit.url());
                continue;
            }
            try {
                JdScrapeService.ScrapeResult result = jdScrapeService.scrape(hit.url());
                if (result.success() && looksLikeJdBody(result.text())) {
                    scraped++;
                    log.info("[SEARCH] scraped real JD url={} chars={}", hit.url(), result.text().length());
                    enriched.add(new SearchHit(
                            hit.title() + "（详情正文）",
                            result.url() != null ? result.url() : hit.url(),
                            truncate(result.text(), 2500),
                            Math.max(hit.score(), 0.85),
                            hit.source() + "+scrape",
                            true));
                } else {
                    log.info("[SEARCH] scrape not usable as JD url={} note={} chars={}",
                            hit.url(), result.note(), result.text() == null ? 0 : result.text().length());
                }
            } catch (Exception ex) {
                log.warn("[SEARCH] scrape failed url={}: {}", hit.url(), ex.getMessage());
            }
        }
        return new EnrichResult(enriched, scraped);
    }

    private boolean looksLikeJdBody(String text) {
        if (text == null || text.length() < 200) return false;
        String t = text.toLowerCase();
        int signals = 0;
        if (t.contains("岗位职责") || t.contains("工作职责") || t.contains("职位描述")) signals++;
        if (t.contains("任职要求") || t.contains("任职资格") || t.contains("岗位要求")) signals++;
        if (t.contains("java") || t.contains("spring") || t.contains("经验") || t.contains("熟悉")) signals++;
        if (t.contains("登录") && t.contains("验证码") && text.length() < 800) return false;
        return signals >= 2 || (text.length() > 800 && signals >= 1);
    }

    private List<SearchHit> preferJobSites(List<SearchHit> hits) {
        List<SearchHit> preferred = new ArrayList<>();
        List<SearchHit> others = new ArrayList<>();
        for (SearchHit h : hits) {
            String url = h.url() == null ? "" : h.url();
            if (JobUrlUtils.isLikelyJobDetail(url)) {
                preferred.add(0, new SearchHit(h.title(), h.url(), h.content(), Math.min(1.0, h.score() + 0.35), h.source(), false));
            } else if (JobUrlUtils.isJobHost(url) || JobUrlUtils.isJobHost(h.title() == null ? "" : h.title())) {
                preferred.add(new SearchHit(h.title(), h.url(), h.content(), Math.min(1.0, h.score() + 0.15), h.source(), false));
            } else {
                others.add(h);
            }
        }
        preferred.addAll(others);
        return preferred;
    }

    private List<SearchHit> searchTavily(String query) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("api_key", appProperties.getSearch().getTavilyApiKey());
        body.put("query", query);
        body.put("search_depth", "basic");
        body.put("include_answer", true);
        body.put("max_results", appProperties.getSearch().getMaxResults());

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        String response = restTemplate.postForObject(
                appProperties.getSearch().getTavilyBaseUrl() + "/search",
                new HttpEntity<>(body, headers),
                String.class);
        List<SearchHit> hits = new ArrayList<>();
        JsonNode root = objectMapper.readTree(response);
        if (root.path("answer").asText("").length() > 0) {
            hits.add(new SearchHit("综合摘要", "", root.path("answer").asText(), 1.0, "tavily-answer", false));
        }
        for (JsonNode node : root.path("results")) {
            hits.add(new SearchHit(
                    node.path("title").asText(""),
                    node.path("url").asText(""),
                    node.path("content").asText(""),
                    node.path("score").asDouble(0.6),
                    "tavily",
                    false));
        }
        return hits;
    }

    private List<SearchHit> searchDuckDuckGo(String query) throws Exception {
        String url = UriComponentsBuilder
                .fromHttpUrl("https://html.duckduckgo.com/html/")
                .queryParam("q", query)
                .encode(StandardCharsets.UTF_8)
                .build()
                .toUriString();
        log.debug("[SEARCH] ddg url={}", url);
        Document doc = Jsoup.connect(url)
                .userAgent("Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 Chrome/122.0.0.0 Safari/537.36")
                .header("Accept-Language", "zh-CN,zh;q=0.9")
                .timeout(12000)
                .get();
        return parseGenericResults(doc, "a.result__a", ".result__snippet", "duckduckgo");
    }

    private List<SearchHit> searchBing(String query) throws Exception {
        String url = UriComponentsBuilder
                .fromHttpUrl("https://www.bing.com/search")
                .queryParam("q", query)
                .queryParam("setlang", "zh-CN")
                .encode(StandardCharsets.UTF_8)
                .build()
                .toUriString();
        log.debug("[SEARCH] bing url={}", url);
        Document doc = Jsoup.connect(url)
                .userAgent("Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 Chrome/122.0.0.0 Safari/537.36")
                .header("Accept-Language", "zh-CN,zh;q=0.9")
                .timeout(12000)
                .get();
        List<SearchHit> hits = new ArrayList<>();
        for (Element li : doc.select("li.b_algo")) {
            Element a = li.selectFirst("h2 a");
            if (a == null) continue;
            Element snippet = li.selectFirst(".b_caption p, .b_algoSlug");
            hits.add(new SearchHit(
                    a.text(),
                    a.absUrl("href"),
                    snippet == null ? "" : snippet.text(),
                    0.55,
                    "bing",
                    false));
            if (hits.size() >= appProperties.getSearch().getMaxResults()) break;
        }
        return hits;
    }

    private List<SearchHit> parseGenericResults(Document doc, String linkSel, String snippetSel, String source) {
        List<SearchHit> hits = new ArrayList<>();
        Elements links = doc.select(linkSel);
        for (Element a : links) {
            String title = a.text();
            if (title.isBlank()) continue;
            Element parent = a.parent();
            String snippet = "";
            if (parent != null) {
                Element sn = parent.selectFirst(snippetSel);
                if (sn == null && a.parent() != null && a.parent().parent() != null) {
                    sn = a.parent().parent().selectFirst(snippetSel);
                }
                if (sn != null) snippet = sn.text();
            }
            // DDG 常用 uddg 参数
            String href = a.hasAttr("href") ? a.attr("href") : a.absUrl("href");
            if (href.contains("uddg=")) {
                href = JobUrlUtils.unwrap(href.startsWith("http") ? href : "https:" + href);
            } else {
                href = a.absUrl("href");
            }
            hits.add(new SearchHit(title, href, snippet, 0.5, source, false));
            if (hits.size() >= appProperties.getSearch().getMaxResults()) break;
        }
        return hits;
    }

    private List<SearchHit> dedupe(List<SearchHit> hits) {
        Map<String, SearchHit> map = new LinkedHashMap<>();
        for (SearchHit h : hits) {
            String key = (h.url() == null || h.url().isBlank() ? h.title() : JobUrlUtils.unwrap(h.url())).trim();
            if (!key.isBlank()) map.putIfAbsent(key, h);
        }
        return new ArrayList<>(map.values());
    }

    private List<SearchHit> fallbackHits(String role, String companies, String note) {
        String r = role == null || role.isBlank() ? "目标岗位" : role;
        return List.of(new SearchHit(
                "检索参考（无真实 JD）",
                "",
                note + " 大厂「" + r + "」常见硬性要求：相关年限、核心技术栈、系统设计与落地；软性：沟通协作、ownership。范围：" + companies,
                0.1,
                "fallback",
                false));
    }

    private String truncate(String text, int max) {
        if (text == null) return "";
        return text.length() <= max ? text : text.substring(0, max) + "…";
    }

    public record SearchHit(String title, String url, String content, double score, String source, boolean realBody) {
    }

    public record SearchResult(List<SearchHit> hits, int scrapedBodies, boolean hasRealJd, String note) {
    }

    private record EnrichResult(List<SearchHit> hits, int scrapedBodies) {
    }
}

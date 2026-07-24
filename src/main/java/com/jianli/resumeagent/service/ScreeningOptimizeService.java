package com.jianli.resumeagent.service;

import com.jianli.resumeagent.domain.GapReport;
import com.jianli.resumeagent.domain.JobRequirement;
import com.jianli.resumeagent.domain.ResumeProfile;
import com.jianli.resumeagent.domain.ScreeningReport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 面向 HR 初筛 / ATS 的确定性优化：关键词前置、意向对齐、经历排序、量化检查、打分。
 * 不编造事实，只重组与突出已有信息。
 */
@Service
public class ScreeningOptimizeService {

    private static final Logger log = LoggerFactory.getLogger(ScreeningOptimizeService.class);

    private static final List<String> TECH_LEXICON = List.of(
            "Java", "Spring", "Spring Boot", "Spring Cloud", "MySQL", "Redis", "Kafka", "RabbitMQ",
            "MongoDB", "Elasticsearch", "Docker", "Kubernetes", "K8s", "JVM", "MyBatis", "Dubbo",
            "Nginx", "Linux", "Git", "CI/CD", "微服务", "分布式", "高并发", "高可用", "性能优化",
            "系统设计", "消息队列", "分库分表", "缓存", "Netty", "Go", "Python", "TypeScript",
            "React", "Vue", "Node.js", "Flink", "Spark", "Hive", "ClickHouse", "Prometheus",
            "Grafana", "AWS", "阿里云", "腾讯云", "单元测试", "集成测试", "多线程", "并发",
            "领域驱动", "DDD", "RPC", "HTTP", "TCP", "Zookeeper", "Nacos", "Sentinel", "SkyWalking"
    );

    /** 招聘广告噪声：公司名/城市/福利/平台文案，绝不能当成候选人技能缺口 */
    private static final Set<String> NOISE_TOKENS = Set.of(
            "招聘", "薪资", "地点", "福利", "五险一金", "年终奖", "加班", "带薪年假", "餐补", "零食",
            "下午茶", "节日福利", "补充医疗保险", "定期体检", "在线", "开聊", "面试", "职位", "岗位",
            "求职", "找工作", "公司", "企业", "客户", "简介", "信息", "频道", "人才", "猎头",
            "广州", "北京", "上海", "深圳", "杭州", "成都", "武汉", "南京", "西安", "苏州", "长沙",
            "东莞", "佛山", "天津", "重庆", "厦门", "青岛", "合肥", "郑州", "南昌",
            "SHEIN", "shein", "智联", "猎聘", "前程无忧", "BOSS", "Boss", "boss", "直聘",
            "字节跳动", "阿里巴巴", "腾讯", "美团", "京东", "百度", "网易", "拼多多", "华为",
            "埃森哲", "学历", "本科", "硕士", "大专", "要求", "优先", "以上", "以及", "相关",
            "工程师招聘", "开发招聘", "后端招聘", "资深后端", "刚刚", "随时随地", "直接", "推荐",
            "热门", "优质", "市场", "竞争力", "薪酬", "真实", "准确", "帮助", "更好", "更快"
    );

    private static final Pattern YEARS = Pattern.compile("(\\d+)\\s*年");
    private static final Pattern TECH_TOKEN = Pattern.compile(
            "(?i)(Spring\\s*Boot|Spring\\s*Cloud|Node\\.?js|CI/?CD|MyBatis|Elasticsearch|Kubernetes|RabbitMQ|MongoDB|ClickHouse|SkyWalking|[A-Za-z][A-Za-z0-9.+#-]{1,20}|微服务|分布式|高并发|高可用|性能优化|系统设计|消息队列|分库分表|多线程|领域驱动)");

    public record OptimizeResult(ResumeProfile resume, ScreeningReport report) {
    }

    public OptimizeResult optimize(ResumeProfile source, JobRequirement jd, GapReport gaps) {
        ResumeProfile resume = shallowCopy(source);
        JobRequirement cleaned = sanitizeJd(jd);
        List<String> keywords = extractKeywords(cleaned);
        String blob = blobOf(resume).toLowerCase(Locale.ROOT);

        // 1) 求职意向对齐 JD 岗位名（HR 3 秒扫视关键）
        if (cleaned != null && notBlank(cleaned.getTitle()) && !isNoiseRequirement(cleaned.getTitle())) {
            resume.setTargetTitle(cleaned.getTitle().trim());
        }

        // 2) 技能：JD 关键词中简历已出现的提到最前；其余保留
        resume.setSkills(reorderSkills(resume.getSkills(), keywords, blob));

        // 3) 项目：按与 JD 关键词相关度排序，相关项目靠前
        resume.setProjects(reorderProjects(resume.getProjects(), keywords));

        // 4) 工作亮点：含关键词/数字的提到前面
        if (resume.getWorkExperiences() != null) {
            for (ResumeProfile.WorkExperience w : resume.getWorkExperiences()) {
                w.setHighlights(reorderHighlights(w.getHighlights(), keywords));
            }
        }

        // 5) 个人总结：优先保留用户原文；仅在过短时补一句意向，禁止整段替换篡改
        resume.setSummary(buildScreeningSummary(resume, cleaned, keywords));

        ScreeningReport report = score(resume, cleaned, gaps, keywords);
        log.info("[SCREEN] score={} matched={} missing={} verdict={} tips={}",
                report.getScore(),
                report.getMatchedKeywords().size(),
                report.getMissingKeywords().size(),
                report.getVerdict(),
                report.getHrTips());
        return new OptimizeResult(resume, report);
    }

    /**
     * 只抽取「技术/能力」关键词；排除公司、城市、福利、招聘平台文案。
     */
    public List<String> extractKeywords(JobRequirement jd) {
        LinkedHashSet<String> set = new LinkedHashSet<>();
        if (jd == null) {
            return List.copyOf(TECH_LEXICON.subList(0, 8));
        }
        String raw = joinJdText(jd);
        // 只从词表命中 + 明确技术 token
        for (String tech : TECH_LEXICON) {
            if (containsIgnoreCase(raw, tech)) {
                set.add(normalizeKeyword(tech));
            }
        }
        Matcher m = TECH_TOKEN.matcher(raw);
        while (m.find()) {
            String t = normalizeKeyword(m.group());
            if (isSkillKeyword(t)) {
                set.add(t);
            }
        }
        // hardRequirements 里只保留短技能短语
        if (jd.getHardRequirements() != null) {
            for (String h : jd.getHardRequirements()) {
                if (isNoiseRequirement(h)) continue;
                for (String tech : TECH_LEXICON) {
                    if (containsIgnoreCase(h, tech)) set.add(normalizeKeyword(tech));
                }
            }
        }
        if (jd.getKeywords() != null) {
            for (String k : jd.getKeywords()) {
                if (isSkillKeyword(k)) set.add(normalizeKeyword(k));
            }
        }
        List<String> list = new ArrayList<>(set);
        return list.size() > 30 ? list.subList(0, 30) : list;
    }

    public JobRequirement sanitizeJd(JobRequirement jd) {
        if (jd == null) return null;
        JobRequirement out = new JobRequirement();
        out.setTitle(cleanTitle(jd.getTitle()));
        out.setCompany(jd.getCompany());
        out.setSourceUrl(jd.getSourceUrl());
        out.setSourceLabel(jd.getSourceLabel());
        out.setRawText(jd.getRawText());
        out.setCredibilityNote(jd.getCredibilityNote());
        out.setHardRequirements(sanitizeRequirementList(jd.getHardRequirements()));
        out.setSoftRequirements(sanitizeRequirementList(jd.getSoftRequirements()));
        List<String> kws = new ArrayList<>();
        for (String k : extractKeywords(jd)) {
            kws.add(k);
        }
        out.setKeywords(kws);
        if (out.getHardRequirements().isEmpty()) {
            out.setHardRequirements(defaultHardForRole(out.getTitle()));
        }
        if (out.getSoftRequirements().isEmpty()) {
            out.setSoftRequirements(List.of("沟通协作", "主人翁意识", "问题推动闭环"));
        }
        return out;
    }

    private List<String> sanitizeRequirementList(List<String> list) {
        if (list == null) return new ArrayList<>();
        List<String> out = new ArrayList<>();
        for (String raw : list) {
            if (isBlank(raw) || isNoiseRequirement(raw)) continue;
            String t = raw.trim();
            if (t.length() > 120) {
                // 过长多半是招聘广告整段，改抽技术词
                for (String tech : TECH_LEXICON) {
                    if (containsIgnoreCase(t, tech) && !out.contains(tech)) {
                        out.add("具备 " + tech + " 相关经验");
                    }
                }
                continue;
            }
            out.add(t);
            if (out.size() >= 12) break;
        }
        return out;
    }

    private boolean isNoiseRequirement(String text) {
        if (isBlank(text)) return true;
        String t = text.trim();
        String lower = t.toLowerCase(Locale.ROOT);
        if (lower.contains("duckduckgo") || lower.contains("zhipin") || lower.contains("zhaopin")
                || lower.contains("liepin") || lower.contains("51job")) {
            return true;
        }
        if (t.contains("招聘") && (t.contains("薪资") || t.contains("地点") || t.contains("福利") || t.contains("开聊"))) {
            return true;
        }
        if (t.contains("为您提供") || t.contains("找工作") || t.contains("在线开聊") || t.contains("海量")) {
            return true;
        }
        // 纯城市/公司名
        if (NOISE_TOKENS.contains(t)) return true;
        int noiseHits = 0;
        for (String n : NOISE_TOKENS) {
            if (n.length() >= 2 && containsIgnoreCase(t, n)) noiseHits++;
        }
        // 噪声词过多且几乎没有技术词 → 丢弃
        boolean hasTech = TECH_LEXICON.stream().anyMatch(tech -> containsIgnoreCase(t, tech));
        return noiseHits >= 3 && !hasTech;
    }

    private boolean isSkillKeyword(String kw) {
        if (isBlank(kw)) return false;
        String t = kw.trim();
        if (t.length() < 2 || t.length() > 24) return false;
        if (NOISE_TOKENS.contains(t) || NOISE_TOKENS.contains(t.toLowerCase(Locale.ROOT))) return false;
        for (String n : NOISE_TOKENS) {
            if (n.equalsIgnoreCase(t)) return false;
        }
        // 必须像技术词：词表命中，或英文技术标识，或已知中文能力词
        for (String tech : TECH_LEXICON) {
            if (tech.equalsIgnoreCase(t) || containsIgnoreCase(tech, t) || containsIgnoreCase(t, tech)) {
                return true;
            }
        }
        return t.matches("(?i)[A-Za-z][A-Za-z0-9.+#/-]{1,23}");
    }

    private String cleanTitle(String title) {
        if (isBlank(title)) return title;
        String t = title.replaceAll("[「」【】]", "").trim();
        if (isNoiseRequirement(t) || t.length() > 40) {
            return "Java 后端工程师";
        }
        return t;
    }

    private List<String> defaultHardForRole(String title) {
        String role = title == null ? "" : title;
        List<String> hard = new ArrayList<>();
        hard.add("扎实的 Java 基础与并发编程能力");
        hard.add("熟悉 Spring Boot / Spring Cloud 微服务开发");
        hard.add("熟悉 MySQL、Redis，具备性能优化经验");
        if (containsIgnoreCase(role, "资深") || containsIgnoreCase(role, "高级")) {
            hard.add("具备复杂业务系统设计与落地经验");
            hard.add("熟悉分布式、高并发、高可用架构");
        }
        hard.add("熟悉至少一种消息队列（Kafka/RabbitMQ 等）");
        return hard;
    }

    private String joinJdText(JobRequirement jd) {
        StringBuilder sb = new StringBuilder();
        if (jd.getTitle() != null) sb.append(jd.getTitle()).append(' ');
        if (jd.getRawText() != null) sb.append(jd.getRawText()).append(' ');
        if (jd.getHardRequirements() != null) jd.getHardRequirements().forEach(h -> sb.append(h).append(' '));
        if (jd.getKeywords() != null) jd.getKeywords().forEach(k -> sb.append(k).append(' '));
        return sb.toString();
    }

    private void addTokens(Set<String> set, String text) {
        // 保留空实现兼容旧调用路径；关键词只走 extractKeywords
        if (isBlank(text)) return;
        for (String tech : TECH_LEXICON) {
            if (containsIgnoreCase(text, tech) && isSkillKeyword(tech)) {
                set.add(normalizeKeyword(tech));
            }
        }
    }

    private List<String> reorderSkills(List<String> skills, List<String> keywords, String blob) {
        LinkedHashSet<String> ordered = new LinkedHashSet<>();
        List<String> existing = skills == null ? List.of() : skills;
        for (String kw : keywords) {
            for (String s : existing) {
                if (s != null && containsIgnoreCase(s, kw)) {
                    ordered.add(s.trim());
                }
            }
            // 简历正文有、技能栏没有：补进技能栏（不编造，只是浮现）
            if (blob.contains(kw.toLowerCase(Locale.ROOT)) && kw.length() <= 24) {
                boolean already = existing.stream().anyMatch(s -> s != null && containsIgnoreCase(s, kw));
                if (!already && looksLikeSkill(kw)) {
                    ordered.add(kw);
                }
            }
        }
        for (String s : existing) {
            if (notBlank(s)) ordered.add(s.trim());
        }
        return new ArrayList<>(ordered);
    }

    private List<ResumeProfile.ProjectExperience> reorderProjects(List<ResumeProfile.ProjectExperience> projects,
                                                                  List<String> keywords) {
        if (projects == null || projects.isEmpty()) return projects;
        List<ResumeProfile.ProjectExperience> copy = new ArrayList<>(projects);
        copy.sort(Comparator.comparingInt((ResumeProfile.ProjectExperience p) -> -relevance(projectBlob(p), keywords)));
        return copy;
    }

    private List<String> reorderHighlights(List<String> highlights, List<String> keywords) {
        if (highlights == null || highlights.isEmpty()) return highlights;
        List<String> copy = new ArrayList<>(highlights);
        copy.sort((a, b) -> {
            int sa = highlightScore(a, keywords);
            int sb = highlightScore(b, keywords);
            return Integer.compare(sb, sa);
        });
        return copy;
    }

    private int highlightScore(String line, List<String> keywords) {
        if (line == null) return 0;
        int score = relevance(line, keywords) * 3;
        if (line.matches(".*\\d+.*")) score += 5; // 量化
        if (line.contains("%") || line.contains("倍") || line.contains("万") || line.contains("QPS")
                || line.contains("tps") || line.contains("提升") || line.contains("降低")) {
            score += 4;
        }
        if (line.startsWith("负责") || line.startsWith("主导") || line.startsWith("独立")
                || line.startsWith("推动") || line.startsWith("设计") || line.startsWith("落地")) {
            score += 2;
        }
        return score;
    }

    private String buildScreeningSummary(ResumeProfile resume, JobRequirement jd, List<String> keywords) {
        String role = firstNonBlank(resume.getTargetTitle(), resume.getCurrentTitle(),
                jd != null ? jd.getTitle() : null, "目标岗位");
        String original = resume.getSummary() == null ? "" : resume.getSummary().trim();

        // 用户已有较完整总结：只补意向，不重写
        if (original.length() > 60 && !original.contains("【系统改写】")) {
            if (notBlank(role) && !original.contains(role) && !original.contains("意向")) {
                return "意向「" + role + "」。" + original;
            }
            return original;
        }

        String years = resume.getYearsOfExperience() == null ? "" : resume.getYearsOfExperience() + "年";
        List<String> topSkills = new ArrayList<>();
        if (resume.getSkills() != null) {
            for (String s : resume.getSkills()) {
                if (topSkills.size() >= 6) break;
                if (notBlank(s)) topSkills.add(s.trim());
            }
        }
        String bestBullet = bestQuantifiedBullet(resume);
        StringBuilder sb = new StringBuilder();
        sb.append(years.isBlank() ? "" : years + "经验，")
                .append("意向「").append(role).append("」。");
        if (!topSkills.isEmpty()) {
            sb.append("核心能力：").append(String.join(" / ", topSkills)).append("。");
        }
        if (notBlank(bestBullet)) {
            sb.append("代表性成果：").append(trimBullet(bestBullet));
            if (!bestBullet.endsWith("。") && !bestBullet.endsWith(".")) sb.append("。");
        }
        if (original.length() > 20) {
            sb.append(original);
        }
        String out = sb.toString();
        return out.length() > 480 ? out.substring(0, 480) + "…" : out;
    }

    private String bestQuantifiedBullet(ResumeProfile resume) {
        List<String> candidates = new ArrayList<>();
        if (resume.getWorkExperiences() != null) {
            for (ResumeProfile.WorkExperience w : resume.getWorkExperiences()) {
                if (w.getHighlights() != null) candidates.addAll(w.getHighlights());
            }
        }
        if (resume.getProjects() != null) {
            for (ResumeProfile.ProjectExperience p : resume.getProjects()) {
                if (p.getAchievements() != null) candidates.addAll(p.getAchievements());
                if (notBlank(p.getDescription())) candidates.add(p.getDescription());
            }
        }
        return candidates.stream()
                .filter(this::notBlank)
                .max(Comparator.comparingInt(s -> highlightScore(s, List.of())))
                .orElse("");
    }

    public ScreeningReport score(ResumeProfile resume, JobRequirement jd, GapReport gaps, List<String> keywords) {
        ScreeningReport report = new ScreeningReport();
        String blob = blobOf(resume).toLowerCase(Locale.ROOT);
        List<String> matched = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (String kw : keywords) {
            if (!isSkillKeyword(kw)) continue;
            if (blob.contains(kw.toLowerCase(Locale.ROOT))) {
                matched.add(kw);
            } else {
                missing.add(kw);
            }
        }
        // 去重 missing 取前 8（只保留技术词）
        missing = new ArrayList<>(new LinkedHashSet<>(missing));
        if (missing.size() > 8) missing = missing.subList(0, 8);

        int score = 45;
        score += Math.min(30, matched.size() * 4);
        score -= Math.min(16, missing.size() * 2);
        if (notBlank(resume.getPhone()) && notBlank(resume.getEmail())) score += 5;
        if (notBlank(resume.getTargetTitle())) score += 5;
        if (resume.getWorkExperiences() != null && !resume.getWorkExperiences().isEmpty()) score += 5;
        if (resume.getProjects() != null && !resume.getProjects().isEmpty()) score += 5;
        if (hasQuantified(resume)) score += 8;
        else report.getRisks().add("成果量化不足：HR 更偏好带数字的结果（耗时/QPS/成本/规模）");
        if (isBlank(resume.getSummary()) || resume.getSummary().length() < 40) {
            score -= 5;
            report.getRisks().add("开头总结偏弱：3 秒扫视抓不住匹配点");
        }
        // 缺口只统计「真实技能向」项；招聘广告噪声不算
        int realMissingGaps = 0;
        if (gaps != null && gaps.getItems() != null) {
            for (var item : gaps.getItems()) {
                if (item.getStatus() != null && item.getStatus().name().equals("MISSING")
                        && item.getRequirement() != null && !isNoiseRequirement(item.getRequirement())) {
                    realMissingGaps++;
                }
            }
        }
        if (realMissingGaps > 0) {
            score -= Math.min(12, realMissingGaps * 2);
            report.getRisks().add("仍有 " + realMissingGaps + " 项能力向缺口未在简历体现");
        }
        score = Math.max(0, Math.min(100, score));

        report.setScore(score);
        report.setMatchedKeywords(matched.size() > 20 ? matched.subList(0, 20) : matched);
        report.setMissingKeywords(missing);
        report.setVerdict(score >= 80 ? "初筛竞争力较强"
                : score >= 65 ? "基本可通过关键词初筛，建议再补量化"
                : score >= 50 ? "存在淘汰风险，需强化岗位关键词与成果"
                : "较难过初筛，建议先补齐关键硬性信息");

        if (!matched.isEmpty()) {
            report.getStrengths().add("已对齐技术关键词：" + String.join("、",
                    matched.subList(0, Math.min(8, matched.size()))));
        }
        if (notBlank(resume.getTargetTitle())) {
            report.getStrengths().add("求职意向明确：" + resume.getTargetTitle());
        }
        report.getHrTips().add("技能栏与项目经历已按 JD 相关度重排，相关内容更靠前");
        report.getHrTips().add("个人总结改为「年限 + 意向岗位 + 核心能力 + 代表成果」结构，便于 HR 3 秒判断");
        if (!missing.isEmpty()) {
            report.getHrTips().add("JD 常见技术点但简历未体现：" + String.join("、",
                    missing.subList(0, Math.min(6, missing.size())))
                    + "。仅当你真实用过时再补充，无需写公司名/城市/福利");
        }
        report.getHrTips().add("导出建议使用「经典」模板，版式更利于 ATS/人工快速阅读");
        return report;
    }

    private boolean hasQuantified(ResumeProfile resume) {
        String blob = blobOf(resume);
        return blob.matches("(?s).*\\d+.*") && (blob.contains("%") || blob.contains("QPS")
                || blob.contains("万") || blob.contains("倍") || blob.contains("提升")
                || blob.contains("降低") || YEARS.matcher(blob).find());
    }

    private int relevance(String text, List<String> keywords) {
        if (text == null || text.isBlank()) return 0;
        int s = 0;
        for (String kw : keywords) {
            if (containsIgnoreCase(text, kw)) s++;
        }
        return s;
    }

    private String projectBlob(ResumeProfile.ProjectExperience p) {
        StringBuilder sb = new StringBuilder();
        sb.append(p.getName()).append(' ').append(p.getRole()).append(' ').append(p.getDescription());
        if (p.getAchievements() != null) p.getAchievements().forEach(a -> sb.append(' ').append(a));
        if (p.getTechStack() != null) p.getTechStack().forEach(t -> sb.append(' ').append(t));
        return sb.toString();
    }

    private String blobOf(ResumeProfile r) {
        if (r == null) return "";
        StringBuilder sb = new StringBuilder();
        sb.append(r.getSummary()).append(' ').append(r.getCurrentTitle()).append(' ').append(r.getTargetTitle());
        if (r.getSkills() != null) r.getSkills().forEach(s -> sb.append(' ').append(s));
        if (r.getWorkExperiences() != null) {
            for (ResumeProfile.WorkExperience w : r.getWorkExperiences()) {
                sb.append(' ').append(w.getCompany()).append(' ').append(w.getTitle());
                if (w.getHighlights() != null) w.getHighlights().forEach(h -> sb.append(' ').append(h));
            }
        }
        if (r.getProjects() != null) {
            for (ResumeProfile.ProjectExperience p : r.getProjects()) {
                sb.append(' ').append(projectBlob(p));
            }
        }
        return sb.toString();
    }

    private ResumeProfile shallowCopy(ResumeProfile src) {
        if (src == null) return new ResumeProfile();
        ResumeProfile r = new ResumeProfile();
        r.setFullName(src.getFullName());
        r.setPhone(src.getPhone());
        r.setEmail(src.getEmail());
        r.setCity(src.getCity());
        r.setCurrentTitle(src.getCurrentTitle());
        r.setTargetTitle(src.getTargetTitle());
        r.setYearsOfExperience(src.getYearsOfExperience());
        r.setSummary(src.getSummary());
        r.setEducation(src.getEducation() == null ? new ArrayList<>() : new ArrayList<>(src.getEducation()));
        r.setWorkExperiences(src.getWorkExperiences() == null ? new ArrayList<>() : deepWorks(src.getWorkExperiences()));
        r.setProjects(src.getProjects() == null ? new ArrayList<>() : deepProjects(src.getProjects()));
        r.setSkills(src.getSkills() == null ? new ArrayList<>() : new ArrayList<>(src.getSkills()));
        r.setCertificates(src.getCertificates() == null ? new ArrayList<>() : new ArrayList<>(src.getCertificates()));
        return r;
    }

    private List<ResumeProfile.WorkExperience> deepWorks(List<ResumeProfile.WorkExperience> list) {
        List<ResumeProfile.WorkExperience> out = new ArrayList<>();
        for (ResumeProfile.WorkExperience w : list) {
            ResumeProfile.WorkExperience n = new ResumeProfile.WorkExperience();
            n.setCompany(w.getCompany());
            n.setTitle(w.getTitle());
            n.setStartDate(w.getStartDate());
            n.setEndDate(w.getEndDate());
            n.setHighlights(w.getHighlights() == null ? new ArrayList<>() : new ArrayList<>(w.getHighlights()));
            out.add(n);
        }
        return out;
    }

    private List<ResumeProfile.ProjectExperience> deepProjects(List<ResumeProfile.ProjectExperience> list) {
        List<ResumeProfile.ProjectExperience> out = new ArrayList<>();
        for (ResumeProfile.ProjectExperience p : list) {
            ResumeProfile.ProjectExperience n = new ResumeProfile.ProjectExperience();
            n.setName(p.getName());
            n.setRole(p.getRole());
            n.setPeriod(p.getPeriod());
            n.setDescription(p.getDescription());
            n.setAchievements(p.getAchievements() == null ? new ArrayList<>() : new ArrayList<>(p.getAchievements()));
            n.setTechStack(p.getTechStack() == null ? new ArrayList<>() : new ArrayList<>(p.getTechStack()));
            out.add(n);
        }
        return out;
    }

    private boolean looksLikeSkill(String kw) {
        return isSkillKeyword(kw);
    }

    private boolean isStop(String t) {
        return NOISE_TOKENS.contains(t);
    }

    private String normalizeKeyword(String t) {
        return t == null ? "" : t.trim();
    }

    private String trimBullet(String s) {
        return s.replaceFirst("^[-•·*]\\s*", "").trim();
    }

    private boolean containsIgnoreCase(String hay, String needle) {
        if (hay == null || needle == null || needle.isBlank()) return false;
        return hay.toLowerCase(Locale.ROOT).contains(needle.toLowerCase(Locale.ROOT));
    }

    private boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    private boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private String firstNonBlank(String... vals) {
        for (String v : vals) {
            if (notBlank(v)) return v.trim();
        }
        return null;
    }
}

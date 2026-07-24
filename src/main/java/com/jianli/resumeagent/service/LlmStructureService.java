package com.jianli.resumeagent.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jianli.resumeagent.domain.GapItem;
import com.jianli.resumeagent.domain.GapReport;
import com.jianli.resumeagent.domain.JobRequirement;
import com.jianli.resumeagent.domain.MatchStatus;
import com.jianli.resumeagent.domain.RequirementType;
import com.jianli.resumeagent.domain.ResumeProfile;
import com.jianli.resumeagent.util.LlmApiError;
import com.jianli.resumeagent.util.LogText;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

@Service
public class LlmStructureService {

    private static final Logger log = LoggerFactory.getLogger(LlmStructureService.class);

    private final ChatClient.Builder chatClientBuilder;
    private final ObjectMapper objectMapper;
    private final HeuristicResumeParser heuristicResumeParser;
    private final ScreeningOptimizeService screeningOptimizeService;
    private final ProfileQualityService profileQualityService;

    public LlmStructureService(ChatClient.Builder chatClientBuilder,
                               ObjectMapper objectMapper,
                               HeuristicResumeParser heuristicResumeParser,
                               ScreeningOptimizeService screeningOptimizeService,
                               ProfileQualityService profileQualityService) {
        this.chatClientBuilder = chatClientBuilder;
        this.objectMapper = objectMapper;
        this.heuristicResumeParser = heuristicResumeParser;
        this.screeningOptimizeService = screeningOptimizeService;
        this.profileQualityService = profileQualityService;
    }

    public ResumeProfile parseResumeText(String rawText) {
        return parseResumeTextDetailed(rawText).value();
    }

    public StructureOutcome<ResumeProfile> parseResumeTextDetailed(String rawText) {
        long start = System.currentTimeMillis();
        String text = PdfTextNormalizer.normalize(rawText);
        ResumeProfile fallback = heuristicResumeParser.parse(text);
        fallback = profileQualityService.patchFromRaw(fallback, text);
        log.info("[LLM] parseResumeText start rawChars={} normalizedChars={} heuristicProjects={} heuristicWorks={} heuristicName={}",
                rawText == null ? 0 : rawText.length(),
                text.length(),
                size(fallback.getProjects()),
                size(fallback.getWorkExperiences()),
                fallback.getFullName());

        String prompt = """
                你是简历信息抽取器。将下列简历原文完整解析为结构化 JSON，字段对应：
                fullName, phone, email, city, currentTitle, targetTitle, yearsOfExperience, summary,
                education[{school,degree,major,startDate,endDate}],
                workExperiences[{company,title,startDate,endDate,highlights[]}],
                projects[{name,role,period,description,achievements[],techStack[]}],
                skills[], certificates[]。
                
                ## 内容红线（最高优先级）
                1. 只抽取，不改写、不润色、不摘要压缩。成果数字、公司名、项目名必须与原文一致。
                2. 禁止编造任何经历、数据、技能；未知字段用 null 或空数组。
                3. 必须完整抽取每一个项目；禁止合并项目、禁止省略 achievements。
                
                ## PDF 断行处理
                原文可能被错误断行（如「推动职位」下一行「发布由…」）。请在语义上合并为完整句子后再写入字段，
                不要把半句话当成独立 bullet 或新项目。
                
                ## 其他
                4. 工作经历 highlights / 项目 achievements 尽量保留原文完整要点（可合并断行，勿缩短）。
                5. fullName 必须是真实姓名（通常文首 2–4 个汉字），禁止填「候选人」。
                6. yearsOfExperience 从「X年经验」等表述提取数字。
                7. 只输出 JSON，不要 markdown。
                
                简历原文：
                %s
                """.formatted(truncate(text, 28000));

        AskResult<ResumeProfile> ask = askJsonDetailed("parseResumeText", prompt, ResumeProfile.class);
        ResumeProfile parsed;
        boolean fromLlm;
        String note;
        if (ask.ok()) {
            parsed = mergePreferComplete(ask.value(), fallback);
            parsed = profileQualityService.patchFromRaw(parsed, text);
            fromLlm = true;
            note = "模型结构化成功";
        } else {
            parsed = profileQualityService.patchFromRaw(fallback, text);
            fromLlm = false;
            note = "模型结构化失败，已用启发式解析：" + ask.error();
            log.warn("[LLM] parseResumeText using heuristic: {}", ask.error());
        }

        int quality = profileQualityService.score(parsed, text);
        List<String> issues = profileQualityService.issues(parsed, text);
        boolean degraded = !fromLlm || quality < 45 || !issues.isEmpty();
        if (!issues.isEmpty()) {
            note = note + "；质量问题：" + String.join("、", issues);
        }
        if (quality < 45 && fromLlm) {
            // 低质量时再试一次更短提示
            log.info("[LLM] parseResumeText low quality={}, retry once", quality);
            AskResult<ResumeProfile> retry = askJsonDetailed("parseResumeText-retry", prompt, ResumeProfile.class);
            if (retry.ok()) {
                ResumeProfile retryMerged = mergePreferComplete(retry.value(), parsed);
                retryMerged = profileQualityService.patchFromRaw(retryMerged, text);
                int q2 = profileQualityService.score(retryMerged, text);
                if (q2 > quality) {
                    parsed = retryMerged;
                    quality = q2;
                    issues = profileQualityService.issues(parsed, text);
                    note = "模型二次抽取后质量=" + quality
                            + (issues.isEmpty() ? "" : ("；仍存：" + String.join("、", issues)));
                    degraded = quality < 45 || !issues.isEmpty();
                }
            }
        }

        parsed.setFromLlm(fromLlm);
        parsed.setDegraded(degraded);
        parsed.setParseQualityScore(quality);
        parsed.setParseNote(note + "（质量分 " + quality + "/100）");

        log.info("[LLM] parseResumeText done {}ms fromLlm={} degraded={} quality={} projects={} works={} skills={} name={}",
                System.currentTimeMillis() - start, fromLlm, degraded, quality,
                size(parsed.getProjects()), size(parsed.getWorkExperiences()),
                size(parsed.getSkills()), parsed.getFullName());

        if (degraded) {
            return StructureOutcome.fallback(parsed, parsed.getParseNote(), quality);
        }
        return StructureOutcome.llm(parsed, quality, parsed.getParseNote());
    }

    public JobRequirement structureJd(String titleHint, String companyHint, String rawText,
                                      String sourceUrl, String sourceLabel) {
        return structureJdDetailed(titleHint, companyHint, rawText, sourceUrl, sourceLabel, false).value();
    }

    public StructureOutcome<JobRequirement> structureJdDetailed(String titleHint, String companyHint, String rawText,
                                                                String sourceUrl, String sourceLabel,
                                                                boolean hasRealJdBody) {
        JobRequirement fallback = heuristicJd(titleHint, companyHint, rawText, sourceUrl, sourceLabel, hasRealJdBody);
        String prompt = """
                将下列岗位描述结构化为 JSON：
                title, company, hardRequirements[], softRequirements[], keywords[], rawText。
                
                重要规则：
                1. hardRequirements / keywords 只保留「对候选人能力的要求」（技术栈、年限、学历门槛、职责能力）。
                2. 严禁把招聘广告噪声写进去：公司品牌安利、城市、薪资福利、五险一金、在线开聊、招聘平台文案、搜索结果标题。
                3. keywords 优先技术词：Java/Spring/MySQL/Redis/Kafka/微服务/高并发 等。
                4. 若原文只是招聘列表摘要、缺少真实 JD（hasRealJdBody=%s），请根据岗位标题推断通用大厂硬性要求，
                   并在 company 填 null；仍不要写具体公司名/城市/薪资。
                只输出 JSON。
                
                标题提示: %s
                公司提示: %s
                原文:
                %s
                """.formatted(
                hasRealJdBody,
                nullToEmpty(titleHint),
                nullToEmpty(companyHint),
                truncate(rawText, 16000)
        );

        AskResult<JobRequirement> ask = askJsonDetailed("structureJd", prompt, JobRequirement.class);
        JobRequirement jd;
        boolean fromLlm;
        String note;
        if (ask.ok()) {
            jd = ask.value();
            fromLlm = true;
            note = hasRealJdBody ? "已从真实 JD 正文结构化" : "未获真实 JD 正文，按岗位标题做通用推断";
        } else {
            jd = fallback;
            fromLlm = false;
            note = "JD 结构化失败，已用启发式：" + ask.error();
        }
        if (jd.getHardRequirements() == null || jd.getHardRequirements().isEmpty()) {
            jd = fallback;
            fromLlm = false;
            note = "硬性要求为空，已回退启发式通用要求";
        }
        if (jd.getTitle() == null || jd.getTitle().isBlank()) {
            jd.setTitle(titleHint);
        }
        if (jd.getCompany() == null || jd.getCompany().isBlank()) {
            jd.setCompany(companyHint);
        }
        jd.setSourceUrl(sourceUrl);
        jd.setSourceLabel(sourceLabel);
        if (jd.getRawText() == null || jd.getRawText().isBlank()) {
            jd.setRawText(truncate(rawText, 8000));
        }
        jd.setRealJdBody(hasRealJdBody);
        jd.setFromLlm(fromLlm);
        jd.setDegraded(!fromLlm || !hasRealJdBody);
        String credibility = note;
        if (!hasRealJdBody) {
            credibility = "⚠ 未抓取到真实招聘详情页，当前为通用大厂要求推断，可信度有限；请粘贴完整 JD 提高精度。"
                    + (jd.getCredibilityNote() == null ? "" : " " + jd.getCredibilityNote());
        }
        jd.setCredibilityNote(credibility);
        jd = screeningSanitize(jd);
        jd.setRealJdBody(hasRealJdBody);
        jd.setFromLlm(fromLlm);
        jd.setDegraded(!fromLlm || !hasRealJdBody);

        if (jd.getDegraded() != null && jd.getDegraded()) {
            return StructureOutcome.fallback(jd, credibility, hasRealJdBody ? 55 : 35);
        }
        return StructureOutcome.llm(jd, 80, note);
    }

    private JobRequirement screeningSanitize(JobRequirement jd) {
        try {
            return screeningOptimizeService.sanitizeJd(jd);
        } catch (Exception ex) {
            log.warn("[LLM] sanitizeJd failed: {}", ex.getMessage());
            return jd;
        }
    }

    private JobRequirement heuristicJd(String titleHint, String companyHint, String rawText,
                                       String sourceUrl, String sourceLabel, boolean hasRealJdBody) {
        JobRequirement jd = new JobRequirement();
        jd.setTitle(titleHint);
        jd.setCompany(companyHint);
        jd.setSourceUrl(sourceUrl);
        jd.setSourceLabel(sourceLabel);
        jd.setRawText(truncate(rawText, 8000));
        jd.setRealJdBody(hasRealJdBody);
        jd.setFromLlm(false);
        jd.setDegraded(true);
        jd.setCredibilityNote(hasRealJdBody
                ? "启发式解析真实 JD 正文"
                : "启发式通用要求（无真实 JD 正文）");
        List<String> hard = new ArrayList<>();
        List<String> soft = new ArrayList<>();
        if (rawText != null && hasRealJdBody) {
            for (String line : rawText.split("[\\n；;]")) {
                String t = line.trim().replaceFirst("^\\d+[.、．]\\s*", "");
                if (t.isEmpty() || t.length() > 100) continue;
                String lower = t.toLowerCase();
                if (lower.contains("招聘") || lower.contains("薪资") || lower.contains("福利") || lower.contains("开聊")
                        || lower.contains("duckduckgo") || lower.contains("zhipin") || lower.contains("智联")
                        || lower.contains("猎聘") || lower.contains("地点：") || lower.contains("五险一金")) {
                    continue;
                }
                if (lower.contains("沟通") || lower.contains("协作") || lower.contains("ownership") || lower.contains("责任心")) {
                    soft.add(t);
                } else if (t.length() >= 4 && t.length() <= 80 && (lower.contains("熟悉") || lower.contains("精通")
                        || lower.contains("掌握") || lower.contains("java") || lower.contains("spring")
                        || lower.contains("mysql") || lower.contains("redis") || lower.contains("kafka")
                        || lower.contains("微服务") || lower.contains("分布式") || lower.contains("高并发"))) {
                    hard.add(t);
                }
            }
        }
        if (hard.isEmpty()) {
            hard.add("扎实的 Java 基础与并发编程能力");
            hard.add("熟悉 Spring Boot / Spring Cloud 微服务开发");
            hard.add("熟悉 MySQL、Redis，具备性能优化经验");
            hard.add("熟悉消息队列与分布式系统设计");
        }
        if (soft.isEmpty()) {
            soft.add("沟通协作与主人翁意识");
        }
        jd.setHardRequirements(hard);
        jd.setSoftRequirements(soft);
        jd.setKeywords(List.of("Java", "Spring Boot", "MySQL", "Redis", "微服务", "高并发"));
        return jd;
    }

    public GapReport analyzeGaps(ResumeProfile profile, JobRequirement target, List<JobRequirement> benchmarks) {
        return analyzeGapsDetailed(profile, target, benchmarks).value();
    }

    public StructureOutcome<GapReport> analyzeGapsDetailed(ResumeProfile profile, JobRequirement target,
                                                           List<JobRequirement> benchmarks) {
        try {
            String prompt = """
                    对比候选人简历与目标 JD（及大厂基准）做【简历初筛视角】缺口分析。
                    假设读者是每天扫几十份简历的 HR / 用人经理：关注硬性门槛、关键词命中、量化成果、岗位匹配清晰度。
                    输出 JSON：
                    {
                      "summary": "用一句话判断初筛通过概率与主因",
                      "items": [{
                        "type": "HARD|SOFT",
                        "requirement": "...",
                        "status": "MATCHED|PARTIAL|MISSING",
                        "evidence": "简历中的依据或为空",
                        "followUpQuestion": "若缺失/部分匹配，用一句中文追问引导用户补充真实经历（优先问能量化的）",
                        "suggestion": "如何写成可通过初筛的表述，勿编造事实"
                      }],
                      "matchedCount": 0,
                      "partialCount": 0,
                      "missingCount": 0
                    }
                    规则：只依据给定信息；禁止虚构；优先列出会导致直接淘汰的硬性项。
                    若目标 JD 标注为通用推断（非真实详情），请在 summary 开头写明「基于通用要求」。
                    
                    简历 JSON:
                    %s
                    
                    目标 JD JSON:
                    %s
                    
                    大厂基准 JD JSON:
                    %s
                    """.formatted(
                    objectMapper.writeValueAsString(profile),
                    objectMapper.writeValueAsString(target),
                    objectMapper.writeValueAsString(benchmarks == null ? List.of() : benchmarks)
            );
            AskResult<GapReport> ask = askJsonDetailed("analyzeGaps", prompt, GapReport.class);
            if (ask.ok()) {
                GapReport report = ask.value();
                recount(report);
                report.setFromLlm(true);
                report.setDegraded(false);
                report.setQualityNote("模型缺口分析完成");
                if (target != null && Boolean.FALSE.equals(target.getRealJdBody())) {
                    report.setDegraded(true);
                    report.setQualityNote("缺口分析基于通用/推断 JD，非真实详情页");
                    if (report.getSummary() != null && !report.getSummary().contains("通用")) {
                        report.setSummary("【基于通用要求】" + report.getSummary());
                    }
                }
                return report.isDegraded()
                        ? StructureOutcome.fallback(report, report.getQualityNote(), 60)
                        : StructureOutcome.llm(report, 80, report.getQualityNote());
            }
            GapReport heuristic = heuristicGap(profile, target);
            return StructureOutcome.fallback(heuristic, "缺口分析模型失败，已启发式对比：" + ask.error(), 40);
        } catch (Exception ex) {
            log.warn("[LLM] analyzeGaps failed: {}", ex.getMessage());
            GapReport heuristic = heuristicGap(profile, target);
            return StructureOutcome.fallback(heuristic, "缺口分析异常，已启发式对比：" + ex.getMessage(), 40);
        }
    }

    public ResumeProfile draftResume(ResumeProfile profile, JobRequirement target, GapReport gaps) {
        return draftResumeDetailed(profile, target, gaps).value();
    }

    public StructureOutcome<ResumeProfile> draftResumeDetailed(ResumeProfile profile, JobRequirement target, GapReport gaps) {
        try {
            String prompt = """
                    你是资深中文互联网招聘顾问 + ATS 优化专家。任务：基于候选人【已确认事实】优化简历 JSON，
                    帮助通过 HR 初筛与 ATS，同时**绝对不篡改事实内容**。
                    
                    ## 内容红线（违反即失败）
                    1. 不得编造公司、项目、职称、学历、证书、数字、成果；不得新增原文没有的经历。
                    2. 不得删除任何项目/工作经历；不得把多条成果合并到只剩一句空话。
                    3. 允许：调整语序、同义润色、关键词前置、相关项目排序、标点与断行修复。
                    4. 成果里的数字、百分比、技术名必须与原简历一致（可换语序，不可改数值）。
                    5. MISSING 硬性要求不要硬写进简历。
                    
                    ## 初筛优化策略
                    1. targetTitle：对齐目标 JD 岗位名（便于 HR 3 秒匹配）。
                    2. summary：在保留原意前提下，写成 3–5 句「年限 + 意向 + 核心栈 + 1 条真实量化成果」；勿另写一套人生。
                    3. skills：把 JD 高频且候选人真实具备的技能提到最前。
                    4. highlights/achievements：可润色为「动作 + 场景 + 技术 + 量化」，但事实来源必须来自原文。
                    5. projects：与 JD 最相关的排前面；关键词仅在原文确有对应事实时显式出现。
                    
                    输出与 ResumeProfile 相同字段的纯 JSON。
                    
                    原简历:
                    %s
                    
                    目标 JD:
                    %s
                    
                    缺口:
                    %s
                    """.formatted(
                    objectMapper.writeValueAsString(profile),
                    objectMapper.writeValueAsString(target),
                    objectMapper.writeValueAsString(gaps)
            );
            AskResult<ResumeProfile> ask = askJsonDetailed("draftResume", prompt, ResumeProfile.class);
            if (!ask.ok()) {
                ResumeProfile copy = profile;
                copy.setDegraded(true);
                copy.setParseNote("改写失败，保留原画像：" + ask.error());
                return StructureOutcome.fallback(copy, copy.getParseNote(), 40);
            }
            ResumeProfile draft = mergePreferComplete(ask.value(), profile);
            if (draft.getFullName() == null) {
                draft.setFullName(profile.getFullName());
            }
            if ((draft.getTargetTitle() == null || draft.getTargetTitle().isBlank())
                    && target != null && target.getTitle() != null) {
                draft.setTargetTitle(target.getTitle());
            }
            draft.setFromLlm(true);
            draft.setDegraded(false);
            draft.setParseNote("初筛向改写完成");
            return StructureOutcome.llm(draft, 80, draft.getParseNote());
        } catch (Exception ex) {
            log.warn("[LLM] draftResume failed: {}", ex.getMessage());
            profile.setDegraded(true);
            profile.setParseNote("改写异常，保留原画像：" + ex.getMessage());
            return StructureOutcome.fallback(profile, profile.getParseNote(), 40);
        }
    }

    public ResumeProfile mergeEnrichment(ResumeProfile profile, String userSupplement) {
        try {
            String prompt = """
                    将用户补充的真实经历合并进简历 JSON。不得编造。只输出合并后的 ResumeProfile JSON。
                    若补充的是项目，追加到 projects，不要覆盖已有项目。
                    
                    当前简历:
                    %s
                    
                    用户补充:
                    %s
                    """.formatted(objectMapper.writeValueAsString(profile), truncate(userSupplement, 6000));
            AskResult<ResumeProfile> ask = askJsonDetailed("mergeEnrichment", prompt, ResumeProfile.class);
            if (!ask.ok()) {
                return profile;
            }
            return mergePreferComplete(ask.value(), profile);
        } catch (Exception ex) {
            log.warn("[LLM] mergeEnrichment failed: {}", ex.getMessage());
            return profile;
        }
    }

    private ResumeProfile mergePreferComplete(ResumeProfile primary, ResumeProfile fallback) {
        if (primary == null) return fallback;
        if (fallback == null) return primary;

        primary.setProjects(preferRicherProjects(primary.getProjects(), fallback.getProjects()));
        primary.setWorkExperiences(preferRicherWorks(primary.getWorkExperiences(), fallback.getWorkExperiences()));

        if (size(primary.getEducation()) < size(fallback.getEducation())) {
            primary.setEducation(fallback.getEducation());
        }
        if (size(primary.getSkills()) < size(fallback.getSkills()) / 2
                || (size(primary.getSkills()) == 0 && size(fallback.getSkills()) > 0)) {
            primary.setSkills(fallback.getSkills());
        }
        if (isBlank(primary.getSummary()) && !isBlank(fallback.getSummary())) {
            primary.setSummary(fallback.getSummary());
        }
        if (isBlank(primary.getFullName()) || "候选人".equals(primary.getFullName())) {
            if (!isBlank(fallback.getFullName()) && !"候选人".equals(fallback.getFullName())) {
                primary.setFullName(fallback.getFullName());
            }
        }
        if ((primary.getYearsOfExperience() == null || primary.getYearsOfExperience() <= 0)
                && fallback.getYearsOfExperience() != null) {
            primary.setYearsOfExperience(fallback.getYearsOfExperience());
        }
        if (isBlank(primary.getPhone()) && !isBlank(fallback.getPhone())) primary.setPhone(fallback.getPhone());
        if (isBlank(primary.getEmail()) && !isBlank(fallback.getEmail())) primary.setEmail(fallback.getEmail());
        if (isBlank(primary.getCity()) && !isBlank(fallback.getCity())) primary.setCity(fallback.getCity());
        return primary;
    }

    private List<ResumeProfile.ProjectExperience> preferRicherProjects(
            List<ResumeProfile.ProjectExperience> primary,
            List<ResumeProfile.ProjectExperience> fallback) {
        int pc = size(primary);
        int fc = size(fallback);
        int pr = projectListChars(primary);
        int fr = projectListChars(fallback);
        double pAvg = pc == 0 ? 0 : (double) pr / pc;
        double fAvg = fc == 0 ? 0 : (double) fr / fc;

        // 启发式条数多但平均很碎（典型 PDF 断行误切）→ 绝不以数量覆盖 LLM
        if (fc > pc && fAvg < 48 && pr >= fr * 0.55) {
            log.info("[LLM] keep LLM projects (heuristic fragmented): llm={}chars/{} vs heur={}chars/{}",
                    pr, pc, fr, fc);
            return primary == null ? fallback : primary;
        }
        if (pc == 0 && fc > 0) {
            log.info("[LLM] restored projects from heuristic: {}", fc);
            return fallback;
        }
        // 仅当启发式内容明显更完整（字数显著更多且条目不碎）才覆盖
        if (fr > pr * 1.35 && fAvg >= 60) {
            log.info("[LLM] restored richer heuristic projects: {}chars/{} > llm {}chars/{}", fr, fc, pr, pc);
            return fallback;
        }
        if (pc > 0 && pr >= fr * 0.7) {
            return primary;
        }
        if (fc > pc && fr >= pr) {
            log.info("[LLM] restored projects from heuristic (more complete): {}", fc);
            return fallback;
        }
        return primary == null ? fallback : primary;
    }

    private List<ResumeProfile.WorkExperience> preferRicherWorks(
            List<ResumeProfile.WorkExperience> primary,
            List<ResumeProfile.WorkExperience> fallback) {
        int pc = size(primary);
        int fc = size(fallback);
        int pr = workListChars(primary);
        int fr = workListChars(fallback);
        if (pc == 0 && fc > 0) {
            log.info("[LLM] restored workExperiences from heuristic: {}", fc);
            return fallback;
        }
        if (fr > pr * 1.35 && fc >= pc) {
            log.info("[LLM] restored richer heuristic works: {}", fc);
            return fallback;
        }
        if (fc > pc && fr >= pr && (pc == 0 || (double) fr / Math.max(fc, 1) >= 40)) {
            log.info("[LLM] restored workExperiences from heuristic: {}", fc);
            return fallback;
        }
        return primary == null ? fallback : primary;
    }

    private int projectListChars(List<ResumeProfile.ProjectExperience> list) {
        if (list == null) return 0;
        int n = 0;
        for (ResumeProfile.ProjectExperience p : list) {
            if (p == null) continue;
            n += len(p.getName()) + len(p.getRole()) + len(p.getPeriod()) + len(p.getDescription());
            if (p.getAchievements() != null) {
                for (String a : p.getAchievements()) n += len(a);
            }
            if (p.getTechStack() != null) {
                for (String t : p.getTechStack()) n += len(t);
            }
        }
        return n;
    }

    private int workListChars(List<ResumeProfile.WorkExperience> list) {
        if (list == null) return 0;
        int n = 0;
        for (ResumeProfile.WorkExperience w : list) {
            if (w == null) continue;
            n += len(w.getCompany()) + len(w.getTitle());
            if (w.getHighlights() != null) {
                for (String h : w.getHighlights()) n += len(h);
            }
        }
        return n;
    }

    private int len(String s) {
        return s == null ? 0 : s.length();
    }

    private <T> AskResult<T> askJsonDetailed(String op, String prompt, Class<T> type) {
        String apiKey = System.getenv().getOrDefault("LLM_API_KEY", "");
        if (apiKey.isBlank() || apiKey.contains("placeholder") || "sk-placeholder".equals(apiKey)) {
            log.info("[LLM] {} skipped (no api key)", op);
            return AskResult.fail("未配置 LLM_API_KEY");
        }
        long start = System.currentTimeMillis();
        try {
            log.info("[LLM] {} request promptChars={} promptPreview={}",
                    op, prompt.length(), LogText.preview(prompt, 600));
            String content = chatClientBuilder.build()
                    .prompt()
                    .system("你只输出合法 JSON，不要代码块标记，不要解释。")
                    .user(prompt)
                    .call()
                    .content();
            log.info("[LLM] {} response chars={} costMs={} preview={}",
                    op,
                    content == null ? 0 : content.length(),
                    System.currentTimeMillis() - start,
                    LogText.preview(content, 800));
            String json = extractJson(content);
            log.debug("[LLM] {} extractedJson={}", op, LogText.preview(json, 1200));
            T value = objectMapper.readValue(json, type);
            return AskResult.ok(value);
        } catch (Exception ex) {
            log.warn("[LLM] {} failed after {}ms: {}", op, System.currentTimeMillis() - start, ex.getMessage(), ex);
            LlmApiError.Detail detail = LlmApiError.fromThrowable(ex);
            if (detail.isRateLimit() || (ex.getMessage() != null && ex.getMessage().contains("429"))) {
                log.warn("[LLM] {} 429 detail: type={} code={} message={} retryAfter={}",
                        op,
                        detail.type().isBlank() ? "-" : detail.type(),
                        detail.code().isBlank() ? "-" : detail.code(),
                        detail.message().isBlank() ? "-" : detail.message(),
                        detail.retryAfter().isBlank() ? "-" : detail.retryAfter());
            }
            return AskResult.fail(detail.isRateLimit()
                    ? detail.summary()
                    : (ex.getMessage() == null ? "unknown" : ex.getMessage()));
        }
    }

    private String extractJson(String content) {
        if (content == null) {
            return "{}";
        }
        String trimmed = content.trim();
        if (trimmed.startsWith("```")) {
            int firstNl = trimmed.indexOf('\n');
            int lastFence = trimmed.lastIndexOf("```");
            if (firstNl > 0 && lastFence > firstNl) {
                trimmed = trimmed.substring(firstNl + 1, lastFence).trim();
                if (trimmed.startsWith("json")) {
                    trimmed = trimmed.substring(4).trim();
                }
            }
        }
        int startObj = trimmed.indexOf('{');
        int endObj = trimmed.lastIndexOf('}');
        if (startObj >= 0 && endObj > startObj) {
            return trimmed.substring(startObj, endObj + 1);
        }
        return trimmed;
    }

    private GapReport heuristicGap(ResumeProfile profile, JobRequirement target) {
        GapReport report = new GapReport();
        List<GapItem> items = new ArrayList<>();
        List<String> hard = target != null ? target.getHardRequirements() : List.of();
        List<String> soft = target != null ? target.getSoftRequirements() : List.of();
        String blob = profileBlob(profile);
        for (String req : hard) {
            items.add(matchItem(RequirementType.HARD, req, blob));
        }
        for (String req : soft) {
            items.add(matchItem(RequirementType.SOFT, req, blob));
        }
        report.setItems(items);
        report.setSummary("【降级】基于关键词启发式对比（模型结构化失败）");
        report.setFromLlm(false);
        report.setDegraded(true);
        report.setQualityNote("启发式缺口对比");
        recount(report);
        return report;
    }

    private GapItem matchItem(RequirementType type, String req, String blob) {
        GapItem item = new GapItem();
        item.setType(type);
        item.setRequirement(req);
        String lowerReq = req.toLowerCase();
        boolean hit = false;
        for (String token : lowerReq.split("[，,；;、\\s]+")) {
            if (token.length() >= 2 && blob.contains(token.toLowerCase())) {
                hit = true;
                break;
            }
        }
        item.setStatus(hit ? MatchStatus.PARTIAL : MatchStatus.MISSING);
        item.setEvidence(hit ? "简历中出现相关关键词" : "");
        item.setFollowUpQuestion("关于「" + req + "」，你是否有可写进简历的真实项目/量化成果？请具体说明。");
        item.setSuggestion("用 STAR 简述背景、行动与可量化结果，避免空泛形容词。");
        return item;
    }

    private void recount(GapReport report) {
        int matched = 0, partial = 0, missing = 0;
        for (GapItem item : report.getItems()) {
            if (item.getStatus() == MatchStatus.MATCHED) {
                matched++;
            } else if (item.getStatus() == MatchStatus.PARTIAL) {
                partial++;
            } else {
                missing++;
            }
        }
        report.setMatchedCount(matched);
        report.setPartialCount(partial);
        report.setMissingCount(missing);
    }

    private String profileBlob(ResumeProfile profile) {
        try {
            return objectMapper.writeValueAsString(profile).toLowerCase();
        } catch (Exception ex) {
            return "";
        }
    }

    private int size(List<?> list) {
        return list == null ? 0 : list.size();
    }

    private boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private String truncate(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max);
    }

    private String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private record AskResult<T>(T value, String error) {
        static <T> AskResult<T> ok(T value) {
            return new AskResult<>(value, null);
        }

        static <T> AskResult<T> fail(String error) {
            return new AskResult<>(null, error == null ? "unknown" : error);
        }

        boolean ok() {
            return value != null && error == null;
        }
    }
}

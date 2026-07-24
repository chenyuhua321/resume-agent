package com.jianli.resumeagent.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jianli.resumeagent.agent.AgentProgressBus;
import com.jianli.resumeagent.domain.AgentPhase;
import com.jianli.resumeagent.domain.GapReport;
import com.jianli.resumeagent.domain.JobRequirement;
import com.jianli.resumeagent.domain.ResumeProfile;
import com.jianli.resumeagent.domain.SessionState;
import com.jianli.resumeagent.memory.SessionStore;
import com.jianli.resumeagent.service.JdScrapeService;
import com.jianli.resumeagent.service.JdSearchService;
import com.jianli.resumeagent.service.LlmStructureService;
import com.jianli.resumeagent.service.ResumeExportService;
import com.jianli.resumeagent.service.ResumeProfileCopy;
import com.jianli.resumeagent.service.ScreeningOptimizeService;
import com.jianli.resumeagent.service.StructureOutcome;
import com.jianli.resumeagent.util.JobUrlUtils;
import com.jianli.resumeagent.util.LogText;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

@Component
public class ResumeAgentTools {

    private static final Logger log = LoggerFactory.getLogger(ResumeAgentTools.class);

    public static final String CTX_SESSION_ID = "sessionId";

    private final SessionStore sessionStore;
    private final JdSearchService jdSearchService;
    private final JdScrapeService jdScrapeService;
    private final LlmStructureService llmStructureService;
    private final ResumeExportService resumeExportService;
    private final ScreeningOptimizeService screeningOptimizeService;
    private final ResumeProfileCopy resumeProfileCopy;
    private final AgentProgressBus progressBus;
    private final ObjectMapper objectMapper;

    /** 兼容同线程直调；跨线程工具回调以 ToolContext 为准 */
    private final ThreadLocal<String> currentSessionId = new ThreadLocal<>();

    public ResumeAgentTools(SessionStore sessionStore,
                            JdSearchService jdSearchService,
                            JdScrapeService jdScrapeService,
                            LlmStructureService llmStructureService,
                            ResumeExportService resumeExportService,
                            ScreeningOptimizeService screeningOptimizeService,
                            ResumeProfileCopy resumeProfileCopy,
                            AgentProgressBus progressBus,
                            ObjectMapper objectMapper) {
        this.sessionStore = sessionStore;
        this.jdSearchService = jdSearchService;
        this.jdScrapeService = jdScrapeService;
        this.llmStructureService = llmStructureService;
        this.resumeExportService = resumeExportService;
        this.screeningOptimizeService = screeningOptimizeService;
        this.resumeProfileCopy = resumeProfileCopy;
        this.progressBus = progressBus;
        this.objectMapper = objectMapper;
    }

    public void bindSession(String sessionId) {
        currentSessionId.set(sessionId);
    }

    public void clearSession() {
        currentSessionId.remove();
    }

    private SessionState session(ToolContext toolContext) {
        String id = null;
        if (toolContext != null && toolContext.getContext() != null) {
            Object v = toolContext.getContext().get(CTX_SESSION_ID);
            if (v != null && !String.valueOf(v).isBlank()) {
                id = String.valueOf(v);
            }
        }
        if (id == null || id.isBlank()) {
            id = currentSessionId.get();
        }
        if (id == null || id.isBlank()) {
            throw new IllegalStateException("未绑定会话");
        }
        return sessionStore.require(id);
    }

    private void progress(SessionState state, String status) {
        progressBus.publish(state.getSessionId(), status);
    }

    @Tool(description = "用已上传简历原文或用户提供的简历文本，解析并更新结构化 ResumeProfile。返回中含 quality/degraded，失败会明确说明。")
    public String parse_resume_profile(
            @ToolParam(description = "可选：若未上传文件，可传入用户口述/粘贴的简历文本") String resumeText,
            ToolContext toolContext) {
        SessionState state = session(toolContext);
        progress(state, "正在解析简历…");
        log.info("[TOOL] parse_resume_profile session={} hasUploaded={} argChars={}",
                state.getSessionId(),
                state.getUploadedRawText() != null && !state.getUploadedRawText().isBlank(),
                resumeText == null ? 0 : resumeText.length());
        String text = resumeText;
        if (text == null || text.isBlank()) {
            text = state.getUploadedRawText();
        }
        if (text == null || text.isBlank()) {
            return "没有可解析的简历文本。请先上传简历文件，或让用户粘贴/口述简历内容。";
        }
        StructureOutcome<ResumeProfile> outcome = llmStructureService.parseResumeTextDetailed(text);
        ResumeProfile profile = outcome.value();
        mergeIdentity(state.getProfile(), profile);
        state.setProfile(profile);
        if (state.getOriginalProfile() == null) {
            state.setOriginalProfile(resumeProfileCopy.deepCopy(profile));
        }
        if (state.getDraft() == null) {
            state.setDraft(resumeProfileCopy.deepCopy(profile));
        }
        state.setPhase(AgentPhase.INGEST);
        progress(state, outcome.degraded()
                ? "简历解析完成（降级：" + outcome.note() + "）"
                : "简历解析完成（质量 " + outcome.qualityScore() + "）");
        String msg = outcome.degraded()
                ? "解析完成但存在降级/质量问题，请在回复中如实告知用户：" + outcome.note()
                : "已解析并更新简历画像";
        String out = toJson(msg, MapProxy.of(
                "degraded", outcome.degraded(),
                "fromLlm", outcome.fromLlm(),
                "qualityScore", outcome.qualityScore(),
                "note", outcome.note(),
                "profile", profile
        ));
        log.info("[TOOL] parse_resume_profile done degraded={} quality={} projects={} works={}",
                outcome.degraded(), outcome.qualityScore(),
                profile.getProjects() == null ? 0 : profile.getProjects().size(),
                profile.getWorkExperiences() == null ? 0 : profile.getWorkExperiences().size());
        return out;
    }

    @Tool(description = "联网检索大厂同类岗位最新任职要求。若未能抓取真实详情页，会明确 degraded=true，勿假装已拿到真实 JD。")
    public String search_job_requirements(
            @ToolParam(description = "目标岗位名称，如 Java 后端工程师") String role,
            @ToolParam(description = "公司提示，逗号分隔，可空") String companyHints,
            ToolContext toolContext) {
        SessionState state = session(toolContext);
        progress(state, "正在联网检索招聘站 JD…");
        log.info("[TOOL] search_job_requirements session={} role={} companies={}",
                state.getSessionId(), role, companyHints);
        String effectiveRole = role;
        if (effectiveRole == null || effectiveRole.isBlank()) {
            effectiveRole = firstNonBlank(state.getProfile().getTargetTitle(), state.getProfile().getCurrentTitle(), "软件工程师");
        }
        JdSearchService.SearchResult search = jdSearchService.searchJobRequirements(effectiveRole, companyHints);
        progress(state, search.hasRealJd()
                ? "已抓取真实 JD 正文，正在结构化…"
                : "未抓到真实详情页，将按通用要求推断…");

        List<JobRequirement> benchmarks = new ArrayList<>();
        StringBuilder joined = new StringBuilder();
        // 优先用真实正文
        for (JdSearchService.SearchHit hit : search.hits()) {
            if (hit.realBody()) {
                joined.append("【真实JD】").append(hit.title()).append('\n')
                        .append(hit.url()).append('\n')
                        .append(hit.content()).append("\n\n");
            }
        }
        if (joined.isEmpty()) {
            for (JdSearchService.SearchHit hit : search.hits()) {
                if ("meta".equals(hit.source()) || "fallback".equals(hit.source())) continue;
                joined.append("【摘要】").append(hit.title()).append('\n')
                        .append(hit.url()).append('\n')
                        .append(hit.content()).append("\n\n");
            }
        }
        if (joined.isEmpty()) {
            joined.append(search.note());
        }

        StructureOutcome<JobRequirement> outcome = llmStructureService.structureJdDetailed(
                effectiveRole,
                companyHints,
                joined.toString(),
                "",
                "web-search-benchmark",
                search.hasRealJd()
        );
        JobRequirement aggregated = outcome.value();
        aggregated.setCredibilityNote(search.note() + " | " + outcome.note());
        benchmarks.add(aggregated);
        state.setBenchmarkJds(benchmarks);
        if (state.getTargetJd() == null) {
            state.setTargetJd(aggregated);
        }
        if (state.getProfile().getTargetTitle() == null || state.getProfile().getTargetTitle().isBlank()) {
            state.getProfile().setTargetTitle(effectiveRole);
        }
        state.setPhase(AgentPhase.JD);
        progress(state, search.hasRealJd() ? "岗位要求已就绪" : "仅有通用推断要求（请建议用户粘贴 JD）");

        String msg = search.hasRealJd()
                ? "已检索并抓取真实岗位要求"
                : "未能抓取真实 JD 详情，已降级为通用大厂要求——请在回复中明确告诉用户，并建议粘贴完整 JD";
        String out = toJson(msg, MapProxy.of(
                "role", effectiveRole,
                "hasRealJd", search.hasRealJd(),
                "scrapedBodies", search.scrapedBodies(),
                "degraded", !search.hasRealJd() || outcome.degraded(),
                "note", search.note(),
                "hits", search.hits(),
                "benchmark", aggregated
        ));
        log.info("[TOOL] search_job_requirements done hasRealJd={} hits={} hardReqs={}",
                search.hasRealJd(), search.hits().size(),
                aggregated.getHardRequirements() == null ? 0 : aggregated.getHardRequirements().size());
        return out;
    }

    @Tool(description = "抓取给定招聘 JD 页面 URL 的正文并结构化为目标 JD。失败时明确返回，勿假装成功。")
    public String scrape_job_url(
            @ToolParam(description = "招聘详情页 URL") String url,
            ToolContext toolContext) {
        SessionState state = session(toolContext);
        String unwrapped = JobUrlUtils.unwrap(url);
        progress(state, "正在抓取 JD 页面…");
        log.info("[TOOL] scrape_job_url session={} url={} unwrapped={}", state.getSessionId(), url, unwrapped);
        JdScrapeService.ScrapeResult result = jdScrapeService.scrape(unwrapped);
        if (!result.success()) {
            log.warn("[TOOL] scrape_job_url failed note={}", result.note());
            progress(state, "JD 抓取失败");
            return toJson("抓取失败，请让用户粘贴 JD 文本", MapProxy.of(
                    "success", false,
                    "degraded", true,
                    "note", result.note(),
                    "url", unwrapped
            ));
        }
        StructureOutcome<JobRequirement> outcome = llmStructureService.structureJdDetailed(
                state.getProfile().getTargetTitle(),
                null,
                result.text(),
                result.url(),
                "scraped-url",
                true
        );
        JobRequirement jd = outcome.value();
        jd.setCredibilityNote(result.note() + " | " + outcome.note());
        state.setTargetJd(jd);
        state.setPhase(AgentPhase.JD);
        progress(state, "目标 JD 已就绪");
        return toJson(outcome.degraded() ? "已抓取但结构化有降级" : "已抓取并结构化目标 JD", MapProxy.of(
                "degraded", outcome.degraded(),
                "note", outcome.note(),
                "jd", jd
        ));
    }

    @Tool(description = "将用户粘贴的 JD 文本结构化并设为目标 JD（视为真实 JD）")
    public String ingest_jd_text(
            @ToolParam(description = "用户粘贴的完整岗位描述") String jdText,
            @ToolParam(description = "岗位名称提示，可空") String titleHint,
            @ToolParam(description = "公司名称提示，可空") String companyHint,
            ToolContext toolContext) {
        SessionState state = session(toolContext);
        if (jdText == null || jdText.isBlank()) {
            return "JD 文本为空";
        }
        progress(state, "正在结构化你粘贴的 JD…");
        StructureOutcome<JobRequirement> outcome = llmStructureService.structureJdDetailed(
                titleHint, companyHint, jdText, "", "user-paste", true);
        JobRequirement jd = outcome.value();
        jd.setCredibilityNote("用户粘贴原文 | " + outcome.note());
        state.setTargetJd(jd);
        if (titleHint != null && !titleHint.isBlank()) {
            state.getProfile().setTargetTitle(titleHint);
        } else if (jd.getTitle() != null) {
            state.getProfile().setTargetTitle(jd.getTitle());
        }
        state.setPhase(AgentPhase.JD);
        return toJson(outcome.degraded() ? "已收录 JD（结构化有降级）" : "已收录目标 JD", MapProxy.of(
                "degraded", outcome.degraded(),
                "note", outcome.note(),
                "jd", jd
        ));
    }

    @Tool(description = "对比简历与目标 JD/大厂基准，生成硬性与软性缺口报告。降级时 degraded=true。")
    public String analyze_gaps(ToolContext toolContext) {
        SessionState state = session(toolContext);
        progress(state, "正在做初筛视角缺口分析…");
        log.info("[TOOL] analyze_gaps session={}", state.getSessionId());
        if (state.getTargetJd() == null && (state.getBenchmarkJds() == null || state.getBenchmarkJds().isEmpty())) {
            return "缺少目标 JD 或基准 JD，请先 ingest_jd_text / scrape_job_url / search_job_requirements";
        }
        JobRequirement target = state.getTargetJd();
        if (target == null) {
            target = state.getBenchmarkJds().get(0);
            state.setTargetJd(target);
        }
        StructureOutcome<GapReport> outcome = llmStructureService.analyzeGapsDetailed(
                state.getProfile(), target, state.getBenchmarkJds());
        GapReport report = outcome.value();
        state.setGapReport(report);
        state.setPhase(AgentPhase.GAP);
        progress(state, "缺口分析完成");
        String msg = outcome.degraded()
                ? "缺口分析完成（降级），请如实告知用户数据来源：" + outcome.note()
                : "缺口分析完成";
        return toJson(msg, MapProxy.of(
                "degraded", outcome.degraded(),
                "note", outcome.note(),
                "report", report
        ));
    }

    @Tool(description = "将用户补充的真实经历合并进简历画像，用于补齐缺口")
    public String enrich_profile(
            @ToolParam(description = "用户补充的项目/技能/量化成果等真实信息") String supplementText,
            ToolContext toolContext) {
        SessionState state = session(toolContext);
        progress(state, "正在合并你补充的经历…");
        ResumeProfile merged = llmStructureService.mergeEnrichment(state.getProfile(), supplementText);
        state.setProfile(merged);
        state.setPhase(AgentPhase.ENRICH);
        return toJson("已合并用户补充信息", merged);
    }

    @Tool(description = "按目标 JD 做 HR/ATS 初筛向改写：关键词对齐、量化表述、相关经历前置。禁止编造。降级时如实说明。")
    public String draft_tailored_resume(ToolContext toolContext) {
        SessionState state = session(toolContext);
        JobRequirement jd = state.getTargetJd();
        if (jd == null && state.getBenchmarkJds() != null && !state.getBenchmarkJds().isEmpty()) {
            jd = state.getBenchmarkJds().get(0);
            state.setTargetJd(jd);
        }
        if (jd == null) {
            return "请先设置目标 JD 或先 search_job_requirements 获取岗位基准";
        }
        progress(state, "正在按初筛标准改写简历…");
        log.info("[TOOL] draft_tailored_resume session={} jdTitle={} realJd={} userEdited={}",
                state.getSessionId(), jd.getTitle(), jd.getRealJdBody(), state.isUserEdited());
        ResumeProfile base = state.isUserEdited() && state.getDraft() != null
                ? state.getDraft() : state.getProfile();
        StructureOutcome<ResumeProfile> draftOutcome = llmStructureService.draftResumeDetailed(
                base,
                jd,
                state.getGapReport()
        );
        var optimized = screeningOptimizeService.optimize(draftOutcome.value(), jd, state.getGapReport());
        state.setDraft(optimized.resume());
        // Agent 改写后仍保留用户可再编辑；不清除 userEdited，但允许继续微调
        state.setScreeningReport(optimized.report());
        state.setPhase(AgentPhase.DRAFT);
        progress(state, "草稿与初筛分已就绪");
        String tip = state.isUserEdited()
                ? "（已基于用户在线编辑稿改写；请提示用户可在「编辑简历」里继续微调并对照原文）"
                : "（请提示用户可打开「编辑简历」微调并对照原文 Diff）";
        String msg = draftOutcome.degraded()
                ? "改写降级：" + draftOutcome.note() + "；仍给出初筛分供参考"
                : "已生成初筛优化版简历草稿";
        msg += tip;
        if (Boolean.FALSE.equals(jd.getRealJdBody())) {
            msg += "（注意：JD 为通用推断，分数仅供参考）";
        }
        return toJson(msg, MapProxy.of(
                "degraded", draftOutcome.degraded() || Boolean.FALSE.equals(jd.getRealJdBody()),
                "draftNote", draftOutcome.note(),
                "jdRealBody", jd.getRealJdBody(),
                "userEdited", state.isUserEdited(),
                "screeningScore", optimized.report().getScore(),
                "verdict", optimized.report().getVerdict(),
                "matchedKeywords", optimized.report().getMatchedKeywords(),
                "missingKeywords", optimized.report().getMissingKeywords(),
                "hrTips", optimized.report().getHrTips(),
                "draft", optimized.resume()
        ));
    }

    @Tool(description = "在已有草稿/画像上再跑一轮 HR 初筛优化（关键词重排、意向对齐、打分），不编造")
    public String optimize_for_hr_screening(ToolContext toolContext) {
        SessionState state = session(toolContext);
        progress(state, "正在做初筛打分优化…");
        JobRequirement jd = state.getTargetJd();
        if (jd == null && state.getBenchmarkJds() != null && !state.getBenchmarkJds().isEmpty()) {
            jd = state.getBenchmarkJds().get(0);
        }
        ResumeProfile source = state.getDraft() != null ? state.getDraft() : state.getProfile();
        var optimized = screeningOptimizeService.optimize(source, jd, state.getGapReport());
        state.setDraft(optimized.resume());
        state.setScreeningReport(optimized.report());
        state.setPhase(AgentPhase.DRAFT);
        return toJson("初筛优化完成", MapProxy.of(
                "screeningScore", optimized.report().getScore(),
                "verdict", optimized.report().getVerdict(),
                "matchedKeywords", optimized.report().getMatchedKeywords(),
                "missingKeywords", optimized.report().getMissingKeywords(),
                "risks", optimized.report().getRisks(),
                "hrTips", optimized.report().getHrTips(),
                "jdRealBody", jd == null ? null : jd.getRealJdBody()
        ));
    }

    @Tool(description = "设置 PDF 导出版式：classic|modern|compact|original（原版式/用户上传模板章节顺序）")
    public String set_export_template(
            @ToolParam(description = "模板名：classic / modern / compact / original") String template,
            ToolContext toolContext) {
        SessionState state = session(toolContext);
        String tpl = (template == null || template.isBlank()) ? "original" : template.trim().toLowerCase();
        state.setResumeTemplate(tpl);
        if ("original".equals(tpl) || "custom".equals(tpl) || "template".equals(tpl)) {
            state.setPreferOriginalLayout(true);
        }
        return "导出版式已设为 " + state.getResumeTemplate()
                + (state.getTemplateFileName() != null ? "（参考模板：" + state.getTemplateFileName() + "）" : "");
    }

    @Tool(description = "导出简历。format: pdf|md|doc；template: classic|modern|compact|original。默认尊重会话当前模板（有用户版式模板时用 original）。导出前会做初筛向排序/润色，但不篡改事实。")
    public String export_resume(
            @ToolParam(description = "导出格式：pdf | md | doc，默认 pdf") String format,
            @ToolParam(description = "可选模板：classic|modern|compact|original") String template,
            ToolContext toolContext) {
        SessionState state = session(toolContext);
        progress(state, "正在导出简历…");
        ensureScreeningDraft(state);
        ResumeProfile source = state.getDraft() != null ? state.getDraft() : state.getProfile();
        String fmt = (format == null || format.isBlank()) ? "pdf" : format.trim().toLowerCase();
        if (template != null && !template.isBlank()) {
            state.setResumeTemplate(template.trim().toLowerCase());
        } else if (state.getResumeTemplate() == null || state.getResumeTemplate().isBlank()) {
            state.setResumeTemplate(state.isPreferOriginalLayout() || state.getTemplateStoredPath() != null
                    ? "original" : "classic");
        }
        Path file = resumeExportService.export(state.getSessionId(), source, fmt,
                state.getResumeTemplate(), state.getExportSectionOrder());
        state.setPdfPath(file.toAbsolutePath().toString());
        state.setPdfReady(true);
        state.setPhase(AgentPhase.EXPORT);
        String url = "/api/sessions/" + state.getSessionId() + "/export?format=" + fmt
                + ("pdf".equals(fmt) ? "&template=" + state.getResumeTemplate() : "");
        String display = (source.getFullName() != null ? source.getFullName() : "resume") + "." + fmt;
        String scoreNote = state.getScreeningReport() == null ? ""
                : "（初筛分 " + state.getScreeningReport().getScore() + "/100）";
        state.addMessage("assistant", "已导出 " + fmt + " · 模板 " + state.getResumeTemplate() + scoreNote,
                new SessionState.FileAttachment("export", display, url, fmt));
        progress(state, "导出完成");
        return "简历已导出为 " + fmt + "（模板 " + state.getResumeTemplate() + "）" + scoreNote
                + "，可在对话中点击文件下载：" + url;
    }

    private void ensureScreeningDraft(SessionState state) {
        // 用户在线编辑过：导出时原样使用，不做强制 screening 重写
        if (state.isUserEdited() && state.getDraft() != null) {
            log.info("[TOOL] ensureScreeningDraft skip optimize (userEdited)");
            return;
        }
        JobRequirement jd = state.getTargetJd();
        if (jd == null && state.getBenchmarkJds() != null && !state.getBenchmarkJds().isEmpty()) {
            jd = state.getBenchmarkJds().get(0);
            state.setTargetJd(jd);
        }
        ResumeProfile source = state.getDraft() != null ? state.getDraft() : state.getProfile();
        if (source == null) return;
        if (state.getDraft() == null && jd != null) {
            source = llmStructureService.draftResume(source, jd, state.getGapReport());
        }
        var optimized = screeningOptimizeService.optimize(source, jd, state.getGapReport());
        state.setDraft(optimized.resume());
        state.setScreeningReport(optimized.report());
        log.info("[TOOL] ensureScreeningDraft score={}", optimized.report().getScore());
    }

    @Tool(description = "将当前草稿（或画像）渲染为 PDF，并标记可下载。等价于 export_resume(pdf)")
    public String generate_resume_pdf(ToolContext toolContext) {
        return export_resume("pdf", null, toolContext);
    }

    @Tool(description = "更新会话阶段：COLLECT|INGEST|JD|GAP|ENRICH|DRAFT|EXPORT")
    public String set_phase(
            @ToolParam(description = "目标阶段名") String phase,
            ToolContext toolContext) {
        SessionState state = session(toolContext);
        try {
            state.setPhase(AgentPhase.valueOf(phase.trim().toUpperCase()));
            return "阶段已更新为 " + state.getPhase();
        } catch (Exception ex) {
            return "非法阶段: " + phase;
        }
    }

    @Tool(description = "查看当前会话摘要：阶段、是否有 JD/缺口/PDF、解析/JD 是否降级等")
    public String get_session_snapshot(ToolContext toolContext) {
        SessionState state = session(toolContext);
        ResumeProfile p = state.getProfile();
        JobRequirement jd = state.getTargetJd();
        return toJson("会话快照", MapProxy.of(
                "phase", state.getPhase(),
                "hasProfile", p != null && p.getFullName() != null,
                "parseDegraded", p != null && Boolean.TRUE.equals(p.getDegraded()),
                "parseNote", p == null ? null : p.getParseNote(),
                "hasUploadedText", state.getUploadedRawText() != null && !state.getUploadedRawText().isBlank(),
                "uploadedFileName", state.getUploadedFileName(),
                "hasStyleTemplate", state.getTemplateStoredPath() != null && !state.getTemplateStoredPath().isBlank(),
                "templateFileName", state.getTemplateFileName(),
                "resumeTemplate", state.getResumeTemplate(),
                "preferOriginalLayout", state.isPreferOriginalLayout(),
                "userEdited", state.isUserEdited(),
                "hasOriginalProfile", state.getOriginalProfile() != null,
                "hasTargetJd", jd != null,
                "jdRealBody", jd == null ? null : jd.getRealJdBody(),
                "jdCredibility", jd == null ? null : jd.getCredibilityNote(),
                "benchmarkCount", state.getBenchmarkJds() == null ? 0 : state.getBenchmarkJds().size(),
                "hasGaps", state.getGapReport() != null,
                "gapDegraded", state.getGapReport() != null && state.getGapReport().isDegraded(),
                "pdfReady", state.isPdfReady(),
                "missingGaps", state.getGapReport() == null ? 0 : state.getGapReport().getMissingCount()
        ));
    }

    private void mergeIdentity(ResumeProfile existing, ResumeProfile parsed) {
        if (existing == null || parsed == null) {
            return;
        }
        if (isBlank(parsed.getTargetTitle()) && !isBlank(existing.getTargetTitle())) {
            parsed.setTargetTitle(existing.getTargetTitle());
        }
        if (isBlank(parsed.getCurrentTitle()) && !isBlank(existing.getCurrentTitle())) {
            parsed.setCurrentTitle(existing.getCurrentTitle());
        }
        if (isBlank(parsed.getCity()) && !isBlank(existing.getCity())) {
            parsed.setCity(existing.getCity());
        }
    }

    private boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return null;
    }

    private String toJson(String message, Object data) {
        try {
            return objectMapper.writeValueAsString(MapProxy.of("message", message, "data", data));
        } catch (Exception ex) {
            return message + " | " + String.valueOf(data);
        }
    }

    static final class MapProxy {
        static java.util.Map<String, Object> of(Object... kv) {
            java.util.LinkedHashMap<String, Object> map = new java.util.LinkedHashMap<>();
            for (int i = 0; i + 1 < kv.length; i += 2) {
                map.put(String.valueOf(kv[i]), kv[i + 1]);
            }
            return map;
        }
    }
}

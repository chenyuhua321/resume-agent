package com.jianli.resumeagent.web;

import com.jianli.resumeagent.agent.ResumeAgentOrchestrator;
import com.jianli.resumeagent.domain.AgentPhase;
import com.jianli.resumeagent.domain.ResumeProfile;
import com.jianli.resumeagent.domain.SessionState;
import com.jianli.resumeagent.memory.SessionStore;
import com.jianli.resumeagent.service.LlmStructureService;
import com.jianli.resumeagent.service.ResumeDiffService;
import com.jianli.resumeagent.service.ResumeExportService;
import com.jianli.resumeagent.service.ResumeParseService;
import com.jianli.resumeagent.service.ResumeProfileCopy;
import com.jianli.resumeagent.service.ResumeSectionOrder;
import com.jianli.resumeagent.service.ScreeningOptimizeService;
import com.jianli.resumeagent.web.dto.ChatRequest;
import com.jianli.resumeagent.web.dto.SessionResponse;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/sessions")
public class SessionController {

    private static final Logger log = LoggerFactory.getLogger(SessionController.class);

    private final SessionStore sessionStore;
    private final ResumeAgentOrchestrator orchestrator;
    private final ResumeParseService resumeParseService;
    private final LlmStructureService llmStructureService;
    private final ResumeExportService resumeExportService;
    private final ScreeningOptimizeService screeningOptimizeService;
    private final ResumeDiffService resumeDiffService;
    private final ResumeProfileCopy resumeProfileCopy;

    public SessionController(SessionStore sessionStore,
                             ResumeAgentOrchestrator orchestrator,
                             ResumeParseService resumeParseService,
                             LlmStructureService llmStructureService,
                             ResumeExportService resumeExportService,
                             ScreeningOptimizeService screeningOptimizeService,
                             ResumeDiffService resumeDiffService,
                             ResumeProfileCopy resumeProfileCopy) {
        this.sessionStore = sessionStore;
        this.orchestrator = orchestrator;
        this.resumeParseService = resumeParseService;
        this.llmStructureService = llmStructureService;
        this.resumeExportService = resumeExportService;
        this.screeningOptimizeService = screeningOptimizeService;
        this.resumeDiffService = resumeDiffService;
        this.resumeProfileCopy = resumeProfileCopy;
    }

    @PostMapping
    public SessionResponse createSession() {
        SessionState state = sessionStore.create();
        state.addMessage("assistant",
                "你好，我是简历 Agent。把简历拖进来，或上传一份喜欢的 PDF 版式模板；"
                        + "我会优化表述、对齐岗位，但不会篡改你的事实内容。");
        return SessionResponse.from(state);
    }

    @GetMapping("/{sessionId}")
    public SessionResponse getSession(@PathVariable String sessionId) {
        return SessionResponse.from(sessionStore.require(sessionId));
    }

    @PostMapping("/{sessionId}/upload")
    public SessionResponse upload(@PathVariable String sessionId,
                                  @RequestParam("file") MultipartFile file,
                                  @RequestParam(defaultValue = "resume") String purpose) throws Exception {
        SessionState state = sessionStore.require(sessionId);
        String kind = purpose == null ? "resume" : purpose.trim().toLowerCase();
        log.info("[API] upload session={} purpose={} file={} size={}",
                sessionId, kind, file.getOriginalFilename(), file.getSize());

        if ("template".equals(kind) || "style".equals(kind) || "layout".equals(kind)) {
            ResumeParseService.StoredResume stored = resumeParseService.storeTemplate(sessionId, file);
            state.setTemplateFileName(stored.originalFileName());
            state.setTemplateStoredPath(stored.storedPath());
            state.setTemplateRawText(stored.rawText());
            state.setExportSectionOrder(ResumeSectionOrder.detect(stored.rawText()));
            state.setPreferOriginalLayout(true);
            state.setResumeTemplate("original");
            String url = "/api/sessions/" + sessionId + "/files/template";
            state.addMessage("user", "上传了导出版式模板",
                    new SessionState.FileAttachment("template", stored.originalFileName(), url, extensionOf(stored.originalFileName())));
            state.addMessage("assistant",
                    "已记住版式模板「" + stored.originalFileName() + "」。之后导出 PDF 可选「原版式/模板」，"
                            + "会按该模板的章节顺序排版（内容仍来自你的简历，不会套用模板里的假数据）。");
            return SessionResponse.from(state);
        }

        ResumeParseService.StoredResume stored = resumeParseService.storeAndExtract(sessionId, file);
        state.setUploadedFileName(stored.originalFileName());
        state.setUploadedStoredPath(stored.storedPath());
        state.setUploadedRawText(stored.rawText());
        state.setExportSectionOrder(ResumeSectionOrder.detect(stored.rawText()));
        state.setPreferOriginalLayout(true);
        if (state.getResumeTemplate() == null || "classic".equals(state.getResumeTemplate())) {
            state.setResumeTemplate("original");
        }
        state.setPhase(AgentPhase.INGEST);
        String uploadUrl = "/api/sessions/" + sessionId + "/files/upload";
        state.addMessage("user", "上传了简历文件",
                new SessionState.FileAttachment("upload", stored.originalFileName(), uploadUrl, extensionOf(stored.originalFileName())));
        try {
            var outcome = llmStructureService.parseResumeTextDetailed(stored.rawText());
            state.setProfile(outcome.value());
            captureOriginalIfAbsent(state, outcome.value());
            if (state.getDraft() == null) {
                state.setDraft(resumeProfileCopy.deepCopy(outcome.value()));
            }
            int projects = outcome.value().getProjects() == null ? 0 : outcome.value().getProjects().size();
            String note = outcome.degraded()
                    ? "已收到「" + stored.originalFileName() + "」。解析有降级（质量 "
                    + outcome.qualityScore() + "）：" + outcome.note()
                    + "。内容不会被篡改，你可以告诉我目标岗位，或点「编辑简历」微调。"
                    : "已收到「" + stored.originalFileName() + "」，识别到 "
                    + projects + " 个项目（解析质量 " + outcome.qualityScore()
                    + "）。可以说目标岗位，或打开「编辑简历」边改边预览。";
            state.addMessage("assistant", note);
        } catch (Exception ex) {
            log.warn("[API] parse after upload failed: {}", ex.getMessage());
            state.addMessage("assistant",
                    "已收到「" + stored.originalFileName() + "」，但自动解析失败：" + ex.getMessage()
                            + "。我会在对话里重新解析。");
        }
        return SessionResponse.from(state);
    }

    @PutMapping(value = "/{sessionId}/draft", consumes = MediaType.APPLICATION_JSON_VALUE)
    public SessionResponse saveDraft(@PathVariable String sessionId,
                                     @RequestBody ResumeProfile body) {
        SessionState state = sessionStore.require(sessionId);
        if (body == null) {
            throw new IllegalArgumentException("草稿内容为空");
        }
        ResumeProfile saved = resumeProfileCopy.deepCopy(body);
        state.setDraft(saved);
        state.setUserEdited(true);
        state.setPhase(AgentPhase.DRAFT);
        log.info("[API] saveDraft session={} userEdited=true projects={}",
                sessionId, saved.getProjects() == null ? 0 : saved.getProjects().size());
        return SessionResponse.from(state);
    }

    @PostMapping(value = "/{sessionId}/preview", consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> preview(@PathVariable String sessionId,
                                       @RequestBody(required = false) ResumeProfile body) {
        SessionState state = sessionStore.require(sessionId);
        ResumeProfile source = body != null ? body
                : (state.getDraft() != null ? state.getDraft() : state.getProfile());
        if (source == null) {
            throw new IllegalStateException("暂无可预览的简历内容");
        }
        String markdown = resumeExportService.toMarkdown(source, state.getExportSectionOrder());
        String html = resumeExportService.toPreviewHtml(source, state.getExportSectionOrder());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("markdown", markdown);
        out.put("html", html);
        out.put("template", state.getResumeTemplate());
        return out;
    }

    @GetMapping("/{sessionId}/diff")
    public ResumeDiffService.DiffResult diff(@PathVariable String sessionId) {
        SessionState state = sessionStore.require(sessionId);
        ResumeProfile original = state.getOriginalProfile();
        if (original == null) {
            original = state.getProfile();
        }
        ResumeProfile current = state.getDraft() != null ? state.getDraft() : state.getProfile();
        return resumeDiffService.diff(original, current, state.getExportSectionOrder());
    }

    @GetMapping("/{sessionId}/files/template")
    public ResponseEntity<Resource> downloadTemplate(@PathVariable String sessionId) throws Exception {
        SessionState state = sessionStore.require(sessionId);
        if (state.getTemplateStoredPath() == null || state.getTemplateStoredPath().isBlank()) {
            throw new IllegalStateException("尚未上传版式模板");
        }
        Path path = Path.of(state.getTemplateStoredPath());
        if (!Files.exists(path)) {
            throw new IllegalStateException("模板文件不存在");
        }
        String name = state.getTemplateFileName() == null ? path.getFileName().toString() : state.getTemplateFileName();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(new FileSystemResource(path));
    }

    @GetMapping("/{sessionId}/files/upload")
    public ResponseEntity<Resource> downloadUpload(@PathVariable String sessionId) throws Exception {
        SessionState state = sessionStore.require(sessionId);
        if (state.getUploadedStoredPath() == null || state.getUploadedStoredPath().isBlank()) {
            throw new IllegalStateException("尚未上传文件");
        }
        Path path = Path.of(state.getUploadedStoredPath());
        if (!Files.exists(path)) {
            throw new IllegalStateException("上传文件不存在");
        }
        String name = state.getUploadedFileName() == null ? path.getFileName().toString() : state.getUploadedFileName();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(new FileSystemResource(path));
    }

    @PostMapping(value = "/{sessionId}/chat", consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> chat(@PathVariable String sessionId,
                                    @Valid @RequestBody ChatRequest request) {
        String reply = orchestrator.chat(sessionId, request.getMessage());
        return Map.of(
                "reply", reply,
                "session", SessionResponse.from(sessionStore.require(sessionId))
        );
    }

    @PostMapping(value = "/{sessionId}/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chatStream(@PathVariable String sessionId,
                                 @Valid @RequestBody ChatRequest request) {
        log.info("[API] chat/stream session={} msgChars={}", sessionId,
                request.getMessage() == null ? 0 : request.getMessage().length());
        return orchestrator.chatStream(sessionId, request.getMessage());
    }

    @PostMapping("/{sessionId}/export")
    public SessionResponse generateExport(@PathVariable String sessionId,
                                          @RequestParam(defaultValue = "pdf") String format,
                                          @RequestParam(defaultValue = "classic") String template) {
        SessionState state = sessionStore.require(sessionId);
        String tpl = resolveTemplate(state, template);
        state.setResumeTemplate(tpl);
        var source = prepareScreeningSource(state);
        Path file = resumeExportService.export(sessionId, source, format, tpl, state.getExportSectionOrder());
        state.setPdfPath(file.toAbsolutePath().toString());
        state.setPdfReady(true);
        state.setPhase(AgentPhase.EXPORT);

        String ext = normalizeExt(format);
        String displayName = (source.getFullName() != null ? source.getFullName() : "resume")
                + (ext.equals("pdf") ? "-" + tpl : "") + "." + ext;
        String url = "/api/sessions/" + sessionId + "/export?format=" + ext
                + (ext.equals("pdf") ? "&template=" + tpl : "");
        String scoreNote = state.getScreeningReport() == null ? ""
                : "，初筛分 " + state.getScreeningReport().getScore() + "/100";
        state.addMessage("assistant", "已生成导出（模板：" + tpl + scoreNote + "）",
                new SessionState.FileAttachment("export", displayName, url, ext));
        log.info("[API] export ready session={} format={} template={} score={} path={}",
                sessionId, ext, tpl,
                state.getScreeningReport() == null ? -1 : state.getScreeningReport().getScore(),
                file);
        return SessionResponse.from(state);
    }

    private String resolveTemplate(SessionState state, String template) {
        if (template != null && !template.isBlank()) {
            return template.trim().toLowerCase();
        }
        if (state.isPreferOriginalLayout() || state.getTemplateStoredPath() != null) {
            return "original";
        }
        return state.getResumeTemplate() == null ? "classic" : state.getResumeTemplate();
    }

    @GetMapping("/{sessionId}/export")
    public ResponseEntity<Resource> downloadExport(@PathVariable String sessionId,
                                                   @RequestParam(defaultValue = "pdf") String format,
                                                   @RequestParam(defaultValue = "classic") String template) throws Exception {
        SessionState state = sessionStore.require(sessionId);
        String tpl = resolveTemplate(state, template);
        state.setResumeTemplate(tpl);
        var source = prepareScreeningSource(state);
        Path path = resumeExportService.export(sessionId, source, format, tpl, state.getExportSectionOrder());
        state.setPdfPath(path.toAbsolutePath().toString());
        state.setPdfReady(true);

        String name = (source != null && source.getFullName() != null ? source.getFullName() : "resume");
        String ext = normalizeExt(format);
        MediaType mediaType = switch (ext) {
            case "md" -> MediaType.parseMediaType("text/markdown;charset=UTF-8");
            case "doc" -> MediaType.parseMediaType("application/msword");
            default -> MediaType.APPLICATION_PDF;
        };
        String filename = name + (ext.equals("pdf") ? "-" + tpl : "") + "." + ext;
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .contentType(mediaType)
                .body(new FileSystemResource(path));
    }

    private com.jianli.resumeagent.domain.ResumeProfile prepareScreeningSource(SessionState state) {
        var source = state.getDraft() != null ? state.getDraft() : state.getProfile();
        if (source == null || (source.getFullName() == null
                && (source.getWorkExperiences() == null || source.getWorkExperiences().isEmpty())
                && (source.getProjects() == null || source.getProjects().isEmpty())
                && (state.getUploadedRawText() == null || state.getUploadedRawText().isBlank()))) {
            throw new IllegalStateException("简历内容不足，请先上传简历或在对话中补充经历");
        }
        if ((source.getProjects() == null || source.getProjects().isEmpty())
                && state.getUploadedRawText() != null) {
            source = llmStructureService.parseResumeText(state.getUploadedRawText());
            state.setProfile(source);
            captureOriginalIfAbsent(state, source);
        }

        // 用户在线编辑过：原样导出，不做 screening 重写
        if (state.isUserEdited() && state.getDraft() != null) {
            log.info("[API] export using user-edited draft as-is");
            return resumeProfileCopy.deepCopy(state.getDraft());
        }

        var jd = state.getTargetJd();
        if (jd == null && state.getBenchmarkJds() != null && !state.getBenchmarkJds().isEmpty()) {
            jd = state.getBenchmarkJds().get(0);
            state.setTargetJd(jd);
        }
        if (state.getDraft() == null && jd != null) {
            source = llmStructureService.draftResume(source, jd, state.getGapReport());
        }
        var optimized = screeningOptimizeService.optimize(source, jd, state.getGapReport());
        state.setDraft(optimized.resume());
        state.setScreeningReport(optimized.report());
        return optimized.resume();
    }

    private void captureOriginalIfAbsent(SessionState state, ResumeProfile profile) {
        if (state.getOriginalProfile() == null && profile != null) {
            state.setOriginalProfile(resumeProfileCopy.deepCopy(profile));
            log.info("[API] captured originalProfile session={}", state.getSessionId());
        }
    }

    @GetMapping("/{sessionId}/pdf")
    public ResponseEntity<Resource> downloadPdf(@PathVariable String sessionId,
                                                @RequestParam(defaultValue = "classic") String template) throws Exception {
        return downloadExport(sessionId, "pdf", template);
    }

    @PostMapping("/{sessionId}/pdf")
    public SessionResponse generatePdf(@PathVariable String sessionId,
                                       @RequestParam(defaultValue = "classic") String template) {
        return generateExport(sessionId, "pdf", template);
    }

    private String normalizeExt(String format) {
        return switch (format.toLowerCase()) {
            case "md", "markdown" -> "md";
            case "doc", "docx", "word" -> "doc";
            default -> "pdf";
        };
    }

    private String extensionOf(String name) {
        if (name == null) return "";
        int i = name.lastIndexOf('.');
        return i >= 0 ? name.substring(i + 1).toLowerCase() : "";
    }
}

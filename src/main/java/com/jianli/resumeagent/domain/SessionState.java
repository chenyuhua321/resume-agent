package com.jianli.resumeagent.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public class SessionState {

    private final String sessionId;
    private final Instant createdAt;
    private AgentPhase phase = AgentPhase.COLLECT;
    private ResumeProfile profile = new ResumeProfile();
    private ResumeProfile draft;
    /** 首次解析成功后的原文快照，永不被 Agent 改写覆盖 */
    private ResumeProfile originalProfile;
    private boolean userEdited;
    private JobRequirement targetJd;
    private List<JobRequirement> benchmarkJds = new ArrayList<>();
    private GapReport gapReport;
    private String uploadedFileName;
    private String uploadedStoredPath;
    private String uploadedRawText;
    private String pdfPath;
    private boolean pdfReady;
    private String resumeTemplate = "classic";
    private ScreeningReport screeningReport;
    private String templateFileName;
    private String templateStoredPath;
    private String templateRawText;
    private List<String> exportSectionOrder = new ArrayList<>();
    private boolean preferOriginalLayout;
    private final List<ChatMessage> messages = new CopyOnWriteArrayList<>();

    public SessionState(String sessionId) {
        this.sessionId = sessionId;
        this.createdAt = Instant.now();
    }

    public String getSessionId() {
        return sessionId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public AgentPhase getPhase() {
        return phase;
    }

    public void setPhase(AgentPhase phase) {
        this.phase = phase;
    }

    public ResumeProfile getProfile() {
        return profile;
    }

    public void setProfile(ResumeProfile profile) {
        this.profile = profile != null ? profile : new ResumeProfile();
    }

    public ResumeProfile getDraft() {
        return draft;
    }

    public void setDraft(ResumeProfile draft) {
        this.draft = draft;
    }

    public ResumeProfile getOriginalProfile() {
        return originalProfile;
    }

    public void setOriginalProfile(ResumeProfile originalProfile) {
        this.originalProfile = originalProfile;
    }

    public boolean isUserEdited() {
        return userEdited;
    }

    public void setUserEdited(boolean userEdited) {
        this.userEdited = userEdited;
    }

    public JobRequirement getTargetJd() {
        return targetJd;
    }

    public void setTargetJd(JobRequirement targetJd) {
        this.targetJd = targetJd;
    }

    public List<JobRequirement> getBenchmarkJds() {
        return benchmarkJds;
    }

    public void setBenchmarkJds(List<JobRequirement> benchmarkJds) {
        this.benchmarkJds = benchmarkJds != null ? benchmarkJds : new ArrayList<>();
    }

    public GapReport getGapReport() {
        return gapReport;
    }

    public void setGapReport(GapReport gapReport) {
        this.gapReport = gapReport;
    }

    public String getUploadedFileName() {
        return uploadedFileName;
    }

    public void setUploadedFileName(String uploadedFileName) {
        this.uploadedFileName = uploadedFileName;
    }

    public String getUploadedStoredPath() {
        return uploadedStoredPath;
    }

    public void setUploadedStoredPath(String uploadedStoredPath) {
        this.uploadedStoredPath = uploadedStoredPath;
    }

    public String getUploadedRawText() {
        return uploadedRawText;
    }

    public void setUploadedRawText(String uploadedRawText) {
        this.uploadedRawText = uploadedRawText;
    }

    public String getPdfPath() {
        return pdfPath;
    }

    public void setPdfPath(String pdfPath) {
        this.pdfPath = pdfPath;
    }

    public boolean isPdfReady() {
        return pdfReady;
    }

    public void setPdfReady(boolean pdfReady) {
        this.pdfReady = pdfReady;
    }

    public String getResumeTemplate() {
        return resumeTemplate;
    }

    public void setResumeTemplate(String resumeTemplate) {
        this.resumeTemplate = resumeTemplate == null || resumeTemplate.isBlank() ? "classic" : resumeTemplate;
    }

    public String getTemplateFileName() {
        return templateFileName;
    }

    public void setTemplateFileName(String templateFileName) {
        this.templateFileName = templateFileName;
    }

    public String getTemplateStoredPath() {
        return templateStoredPath;
    }

    public void setTemplateStoredPath(String templateStoredPath) {
        this.templateStoredPath = templateStoredPath;
    }

    public String getTemplateRawText() {
        return templateRawText;
    }

    public void setTemplateRawText(String templateRawText) {
        this.templateRawText = templateRawText;
    }

    public List<String> getExportSectionOrder() {
        return exportSectionOrder;
    }

    public void setExportSectionOrder(List<String> exportSectionOrder) {
        this.exportSectionOrder = exportSectionOrder != null ? exportSectionOrder : new ArrayList<>();
    }

    public boolean isPreferOriginalLayout() {
        return preferOriginalLayout;
    }

    public void setPreferOriginalLayout(boolean preferOriginalLayout) {
        this.preferOriginalLayout = preferOriginalLayout;
    }

    public ScreeningReport getScreeningReport() {
        return screeningReport;
    }

    public void setScreeningReport(ScreeningReport screeningReport) {
        this.screeningReport = screeningReport;
    }

    public List<ChatMessage> getMessages() {
        return messages;
    }

    public void addMessage(String role, String content) {
        messages.add(new ChatMessage(role, content, Instant.now(), null));
    }

    public void addMessage(String role, String content, FileAttachment attachment) {
        messages.add(new ChatMessage(role, content, Instant.now(), attachment));
    }

    public static class ChatMessage {
        private final String role;
        private final String content;
        private final Instant timestamp;
        private final FileAttachment attachment;

        public ChatMessage(String role, String content, Instant timestamp, FileAttachment attachment) {
            this.role = role;
            this.content = content;
            this.timestamp = timestamp;
            this.attachment = attachment;
        }

        public String getRole() {
            return role;
        }

        public String getContent() {
            return content;
        }

        public Instant getTimestamp() {
            return timestamp;
        }

        public FileAttachment getAttachment() {
            return attachment;
        }
    }

    public static class FileAttachment {
        private final String kind;
        private final String fileName;
        private final String url;
        private final String format;

        public FileAttachment(String kind, String fileName, String url, String format) {
            this.kind = kind;
            this.fileName = fileName;
            this.url = url;
            this.format = format;
        }

        public String getKind() {
            return kind;
        }

        public String getFileName() {
            return fileName;
        }

        public String getUrl() {
            return url;
        }

        public String getFormat() {
            return format;
        }
    }
}

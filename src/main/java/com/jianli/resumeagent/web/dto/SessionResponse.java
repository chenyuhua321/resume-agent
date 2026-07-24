package com.jianli.resumeagent.web.dto;

import com.jianli.resumeagent.domain.AgentPhase;
import com.jianli.resumeagent.domain.GapReport;
import com.jianli.resumeagent.domain.JobRequirement;
import com.jianli.resumeagent.domain.ResumeProfile;
import com.jianli.resumeagent.domain.SessionState;

import java.time.Instant;
import java.util.List;

public class SessionResponse {

    private String sessionId;
    private Instant createdAt;
    private AgentPhase phase;
    private ResumeProfile profile;
    private ResumeProfile draft;
    private boolean hasOriginalProfile;
    private boolean userEdited;
    private boolean editable;
    private JobRequirement targetJd;
    private List<JobRequirement> benchmarkJds;
    private GapReport gapReport;
    private String uploadedFileName;
    private boolean pdfReady;
    private String resumeTemplate;
    private boolean preferOriginalLayout;
    private boolean hasStyleTemplate;
    private String templateFileName;
    private com.jianli.resumeagent.domain.ScreeningReport screeningReport;
    private List<SessionState.ChatMessage> messages;

    public static SessionResponse from(SessionState state) {
        SessionResponse response = new SessionResponse();
        response.sessionId = state.getSessionId();
        response.createdAt = state.getCreatedAt();
        response.phase = state.getPhase();
        response.profile = state.getProfile();
        response.draft = state.getDraft();
        response.hasOriginalProfile = state.getOriginalProfile() != null;
        response.userEdited = state.isUserEdited();
        response.editable = hasEditableContent(state);
        response.targetJd = state.getTargetJd();
        response.benchmarkJds = state.getBenchmarkJds();
        response.gapReport = state.getGapReport();
        response.uploadedFileName = state.getUploadedFileName();
        response.pdfReady = state.isPdfReady();
        response.resumeTemplate = state.getResumeTemplate();
        response.preferOriginalLayout = state.isPreferOriginalLayout();
        response.hasStyleTemplate = state.getTemplateStoredPath() != null && !state.getTemplateStoredPath().isBlank();
        response.templateFileName = state.getTemplateFileName();
        response.screeningReport = state.getScreeningReport();
        response.messages = state.getMessages();
        return response;
    }

    private static boolean hasEditableContent(SessionState state) {
        ResumeProfile p = state.getDraft() != null ? state.getDraft() : state.getProfile();
        if (p == null) return false;
        return (p.getFullName() != null && !p.getFullName().isBlank())
                || (p.getSummary() != null && !p.getSummary().isBlank())
                || (p.getProjects() != null && !p.getProjects().isEmpty())
                || (p.getWorkExperiences() != null && !p.getWorkExperiences().isEmpty())
                || (state.getUploadedRawText() != null && !state.getUploadedRawText().isBlank());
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

    public ResumeProfile getProfile() {
        return profile;
    }

    public ResumeProfile getDraft() {
        return draft;
    }

    public boolean isHasOriginalProfile() {
        return hasOriginalProfile;
    }

    public boolean isUserEdited() {
        return userEdited;
    }

    public boolean isEditable() {
        return editable;
    }

    public JobRequirement getTargetJd() {
        return targetJd;
    }

    public List<JobRequirement> getBenchmarkJds() {
        return benchmarkJds;
    }

    public GapReport getGapReport() {
        return gapReport;
    }

    public String getUploadedFileName() {
        return uploadedFileName;
    }

    public boolean isPdfReady() {
        return pdfReady;
    }

    public String getResumeTemplate() {
        return resumeTemplate;
    }

    public boolean isPreferOriginalLayout() {
        return preferOriginalLayout;
    }

    public boolean isHasStyleTemplate() {
        return hasStyleTemplate;
    }

    public String getTemplateFileName() {
        return templateFileName;
    }

    public com.jianli.resumeagent.domain.ScreeningReport getScreeningReport() {
        return screeningReport;
    }

    public List<SessionState.ChatMessage> getMessages() {
        return messages;
    }
}

package com.jianli.resumeagent.domain;

import java.util.ArrayList;
import java.util.List;

public class JobRequirement {

    private String title;
    private String company;
    private String sourceUrl;
    private String sourceLabel;
    private List<String> hardRequirements = new ArrayList<>();
    private List<String> softRequirements = new ArrayList<>();
    private List<String> keywords = new ArrayList<>();
    private String rawText;
    private String credibilityNote;
    /** 是否抓到真实详情页正文（非列表摘要/通用推断） */
    private Boolean realJdBody;
    private Boolean fromLlm;
    private Boolean degraded;

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getCompany() {
        return company;
    }

    public void setCompany(String company) {
        this.company = company;
    }

    public String getSourceUrl() {
        return sourceUrl;
    }

    public void setSourceUrl(String sourceUrl) {
        this.sourceUrl = sourceUrl;
    }

    public String getSourceLabel() {
        return sourceLabel;
    }

    public void setSourceLabel(String sourceLabel) {
        this.sourceLabel = sourceLabel;
    }

    public List<String> getHardRequirements() {
        return hardRequirements;
    }

    public void setHardRequirements(List<String> hardRequirements) {
        this.hardRequirements = hardRequirements != null ? hardRequirements : new ArrayList<>();
    }

    public List<String> getSoftRequirements() {
        return softRequirements;
    }

    public void setSoftRequirements(List<String> softRequirements) {
        this.softRequirements = softRequirements != null ? softRequirements : new ArrayList<>();
    }

    public List<String> getKeywords() {
        return keywords;
    }

    public void setKeywords(List<String> keywords) {
        this.keywords = keywords != null ? keywords : new ArrayList<>();
    }

    public String getRawText() {
        return rawText;
    }

    public void setRawText(String rawText) {
        this.rawText = rawText;
    }

    public String getCredibilityNote() {
        return credibilityNote;
    }

    public void setCredibilityNote(String credibilityNote) {
        this.credibilityNote = credibilityNote;
    }

    public Boolean getRealJdBody() {
        return realJdBody;
    }

    public void setRealJdBody(Boolean realJdBody) {
        this.realJdBody = realJdBody;
    }

    public Boolean getFromLlm() {
        return fromLlm;
    }

    public void setFromLlm(Boolean fromLlm) {
        this.fromLlm = fromLlm;
    }

    public Boolean getDegraded() {
        return degraded;
    }

    public void setDegraded(Boolean degraded) {
        this.degraded = degraded;
    }
}

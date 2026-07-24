package com.jianli.resumeagent.web.dto;

public class JdSubmitRequest {

    private String jdText;
    private String jdUrl;
    private String targetTitle;
    private String companyHints;

    public String getJdText() {
        return jdText;
    }

    public void setJdText(String jdText) {
        this.jdText = jdText;
    }

    public String getJdUrl() {
        return jdUrl;
    }

    public void setJdUrl(String jdUrl) {
        this.jdUrl = jdUrl;
    }

    public String getTargetTitle() {
        return targetTitle;
    }

    public void setTargetTitle(String targetTitle) {
        this.targetTitle = targetTitle;
    }

    public String getCompanyHints() {
        return companyHints;
    }

    public void setCompanyHints(String companyHints) {
        this.companyHints = companyHints;
    }
}

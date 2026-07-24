package com.jianli.resumeagent.domain;

/**
 * 结构化/检索结果的质量元信息，避免「失败却假装成功」。
 */
public class QualityMeta {

    private boolean fromLlm;
    private boolean degraded;
    private String source;
    private String note;
    private int qualityScore;

    public static QualityMeta ok(String source) {
        QualityMeta m = new QualityMeta();
        m.fromLlm = true;
        m.degraded = false;
        m.source = source;
        m.note = "模型结构化成功";
        m.qualityScore = 80;
        return m;
    }

    public static QualityMeta degraded(String source, String note) {
        QualityMeta m = new QualityMeta();
        m.fromLlm = false;
        m.degraded = true;
        m.source = source;
        m.note = note;
        m.qualityScore = 40;
        return m;
    }

    public boolean isFromLlm() {
        return fromLlm;
    }

    public void setFromLlm(boolean fromLlm) {
        this.fromLlm = fromLlm;
    }

    public boolean isDegraded() {
        return degraded;
    }

    public void setDegraded(boolean degraded) {
        this.degraded = degraded;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public String getNote() {
        return note;
    }

    public void setNote(String note) {
        this.note = note;
    }

    public int getQualityScore() {
        return qualityScore;
    }

    public void setQualityScore(int qualityScore) {
        this.qualityScore = qualityScore;
    }
}

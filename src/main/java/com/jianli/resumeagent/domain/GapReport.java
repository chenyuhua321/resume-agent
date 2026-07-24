package com.jianli.resumeagent.domain;

import java.util.ArrayList;
import java.util.List;

public class GapReport {

    private List<GapItem> items = new ArrayList<>();
    private String summary;
    private int matchedCount;
    private int partialCount;
    private int missingCount;
    /** true=LLM 结构化；false=启发式降级 */
    private boolean fromLlm = true;
    private boolean degraded;
    private String qualityNote;

    public List<GapItem> getItems() {
        return items;
    }

    public void setItems(List<GapItem> items) {
        this.items = items != null ? items : new ArrayList<>();
    }

    public String getSummary() {
        return summary;
    }

    public void setSummary(String summary) {
        this.summary = summary;
    }

    public int getMatchedCount() {
        return matchedCount;
    }

    public void setMatchedCount(int matchedCount) {
        this.matchedCount = matchedCount;
    }

    public int getPartialCount() {
        return partialCount;
    }

    public void setPartialCount(int partialCount) {
        this.partialCount = partialCount;
    }

    public int getMissingCount() {
        return missingCount;
    }

    public void setMissingCount(int missingCount) {
        this.missingCount = missingCount;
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

    public String getQualityNote() {
        return qualityNote;
    }

    public void setQualityNote(String qualityNote) {
        this.qualityNote = qualityNote;
    }
}

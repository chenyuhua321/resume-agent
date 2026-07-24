package com.jianli.resumeagent.service;

/**
 * LLM/启发式结构化结果包装，失败时明确 degraded，禁止假装成功。
 */
public record StructureOutcome<T>(
        T value,
        boolean fromLlm,
        boolean degraded,
        String note,
        int qualityScore
) {
    public static <T> StructureOutcome<T> llm(T value, int qualityScore, String note) {
        return new StructureOutcome<>(value, true, false, note, qualityScore);
    }

    public static <T> StructureOutcome<T> fallback(T value, String note, int qualityScore) {
        return new StructureOutcome<>(value, false, true, note, qualityScore);
    }
}

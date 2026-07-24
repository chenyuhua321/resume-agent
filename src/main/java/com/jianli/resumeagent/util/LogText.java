package com.jianli.resumeagent.util;

/**
 * 日志文本截断/脱敏，避免把整份简历或 Key 打爆日志。
 */
public final class LogText {

    private LogText() {
    }

    public static String preview(String text, int max) {
        if (text == null) {
            return "null";
        }
        String oneLine = text.replace("\r", "\\r").replace("\n", "\\n").replace("\t", " ");
        if (oneLine.length() <= max) {
            return oneLine;
        }
        return oneLine.substring(0, max) + "...(+" + (oneLine.length() - max) + " chars)";
    }

    public static String preview(String text) {
        return preview(text, 800);
    }

    public static String maskSecret(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        if (value.length() <= 8) {
            return "****";
        }
        return value.substring(0, 4) + "****" + value.substring(value.length() - 4);
    }

    public static String safeJsonPreview(String json, int max) {
        return preview(json, max);
    }
}

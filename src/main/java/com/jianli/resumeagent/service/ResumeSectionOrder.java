package com.jianli.resumeagent.service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从简历/模板原文识别章节顺序，供「原版式」导出使用。
 */
public final class ResumeSectionOrder {

    private static final Pattern HEADER = Pattern.compile(
            "(?m)^(个人总结|自我评价|职业概述|简介|基本信息|联系方式|教育|教育经历|学历|"
                    + "工作|工作经历|实习经历|项目|项目经历|项目经验|核心项目经历|"
                    + "专业技能|技能|技术栈|证书|获奖|荣誉)[^\\n]{0,8}$");

    private ResumeSectionOrder() {
    }

    public static List<String> detect(String rawText) {
        LinkedHashSet<String> order = new LinkedHashSet<>();
        if (rawText == null || rawText.isBlank()) {
            return defaultOrder();
        }
        Matcher m = HEADER.matcher(rawText.replace("\r", ""));
        while (m.find()) {
            order.add(canonicalize(m.group(1)));
        }
        if (order.isEmpty()) {
            return defaultOrder();
        }
        // 保证关键章节齐全（缺的补到末尾）
        for (String d : defaultOrder()) {
            order.add(d);
        }
        return new ArrayList<>(order);
    }

    public static List<String> defaultOrder() {
        return List.of("个人优势", "专业技能", "工作经历", "项目经历", "教育经历", "证书");
    }

    public static String canonicalize(String header) {
        String h = header == null ? "" : header.trim();
        return switch (h) {
            case "个人总结", "自我评价", "职业概述", "简介" -> "个人优势";
            case "技能", "专业技能", "技术栈" -> "专业技能";
            case "工作", "工作经历", "实习经历" -> "工作经历";
            case "项目", "项目经历", "项目经验", "核心项目经历" -> "项目经历";
            case "教育", "教育经历", "学历" -> "教育经历";
            case "证书", "获奖", "荣誉" -> "证书";
            case "基本信息", "联系方式" -> "基本信息";
            default -> h;
        };
    }

    public static String labelOf(String canonical) {
        if (canonical == null) return "";
        return canonical.toLowerCase(Locale.ROOT).contains("skill") ? "专业技能" : canonical;
    }
}

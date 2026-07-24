package com.jianli.resumeagent.service;

import com.jianli.resumeagent.domain.ResumeProfile;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 简历结构化质量校验：姓名/年限/技能/项目等关键字段。
 */
@Service
public class ProfileQualityService {

    private static final Pattern CN_NAME = Pattern.compile("^[\\u4e00-\\u9fa5]{2,4}$");
    private static final Pattern YEARS_IN_TEXT = Pattern.compile("(\\d{1,2})\\s*年(?:工作)?经验");

    public int score(ResumeProfile profile, String rawText) {
        if (profile == null) return 0;
        int score = 0;
        if (hasRealName(profile.getFullName())) score += 20;
        if (profile.getYearsOfExperience() != null && profile.getYearsOfExperience() > 0) score += 10;
        if (notBlank(profile.getPhone()) || notBlank(profile.getEmail())) score += 10;
        if (size(profile.getSkills()) >= 3) score += 15;
        else if (size(profile.getSkills()) >= 1) score += 8;
        if (size(profile.getWorkExperiences()) >= 1) score += 15;
        if (size(profile.getProjects()) >= 1) score += 20;
        else if (rawText != null && (rawText.contains("项目经历") || rawText.contains("项目经验"))) score -= 10;
        if (notBlank(profile.getSummary()) && profile.getSummary().length() > 40
                && !profile.getSummary().equals(rawText)) score += 10;
        return Math.max(0, Math.min(100, score));
    }

    public List<String> issues(ResumeProfile profile, String rawText) {
        List<String> issues = new ArrayList<>();
        if (profile == null) {
            issues.add("画像为空");
            return issues;
        }
        if (!hasRealName(profile.getFullName())) {
            issues.add("姓名未正确识别");
        }
        if (profile.getYearsOfExperience() == null || profile.getYearsOfExperience() <= 0) {
            if (rawText != null && YEARS_IN_TEXT.matcher(rawText).find()) {
                issues.add("工作年限未抽取（原文有年限信息）");
            }
        }
        if (size(profile.getSkills()) == 0 && rawText != null
                && (rawText.contains("技能") || rawText.contains("技术栈"))) {
            issues.add("技能列表为空");
        }
        if (size(profile.getProjects()) == 0 && rawText != null
                && (rawText.contains("项目经历") || rawText.contains("项目经验"))) {
            issues.add("项目经历丢失");
        }
        if (size(profile.getWorkExperiences()) == 0 && rawText != null
                && (rawText.contains("工作经历") || rawText.contains("工作经验"))) {
            issues.add("工作经历丢失");
        }
        return issues;
    }

    public boolean isAcceptable(ResumeProfile profile, String rawText) {
        return score(profile, rawText) >= 45 && issues(profile, rawText).stream()
                .noneMatch(i -> i.contains("项目经历丢失") || i.contains("姓名未正确识别"));
    }

    /** 从原文补洞：姓名、年限等启发式漏抽时补齐 */
    public ResumeProfile patchFromRaw(ResumeProfile profile, String rawText) {
        if (profile == null) profile = new ResumeProfile();
        if (rawText == null || rawText.isBlank()) return profile;

        if (!hasRealName(profile.getFullName())) {
            String name = guessName(rawText);
            if (name != null) profile.setFullName(name);
        }
        if (profile.getYearsOfExperience() == null || profile.getYearsOfExperience() <= 0) {
            Matcher m = YEARS_IN_TEXT.matcher(rawText);
            if (m.find()) {
                profile.setYearsOfExperience(Integer.parseInt(m.group(1)));
            }
        }
        return profile;
    }

    public String guessName(String rawText) {
        String[] lines = rawText.replace("\r", "").split("\n");
        for (int i = 0; i < Math.min(8, lines.length); i++) {
            String line = lines[i].trim()
                    .replaceAll("简历|个人简历|Curriculum Vitae|CV", "")
                    .trim();
            if (CN_NAME.matcher(line).matches()) {
                return line;
            }
            // 「姓名：张三」
            Matcher labeled = Pattern.compile("(?:姓名|名字)\\s*[:：]\\s*([\\u4e00-\\u9fa5]{2,4})").matcher(line);
            if (labeled.find()) return labeled.group(1);
        }
        return null;
    }

    public boolean hasRealName(String name) {
        if (name == null || name.isBlank()) return false;
        String n = name.trim();
        if ("候选人".equals(n) || "未知".equals(n) || "user".equalsIgnoreCase(n)) return false;
        return CN_NAME.matcher(n).matches() || (n.length() >= 2 && n.length() <= 40);
    }

    private boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    private int size(List<?> list) {
        return list == null ? 0 : list.size();
    }
}

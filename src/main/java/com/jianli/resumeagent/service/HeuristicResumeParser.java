package com.jianli.resumeagent.service;

import com.jianli.resumeagent.domain.ResumeProfile;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * LLM 不可用时的轻量简历抽取回退，保证演示链路可走通。
 */
@Service
public class HeuristicResumeParser {

    private static final Pattern PHONE = Pattern.compile("1[3-9]\\d{9}");
    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern SECTION = Pattern.compile("^(个人总结|自我评价|职业概述|教育|教育经历|工作|工作经历|项目|项目经历|项目经验|核心项目经历|专业技能|技能|证书|获奖).{0,8}$");
    private static final Pattern CN_NAME = Pattern.compile("^[\\u4e00-\\u9fa5]{2,4}$");
    private static final Pattern YEARS = Pattern.compile("(\\d{1,2})\\s*年(?:以上)?(?:工作)?经验");

    public ResumeProfile parse(String rawText) {
        ResumeProfile profile = new ResumeProfile();
        if (rawText == null || rawText.isBlank()) {
            return profile;
        }
        String text = PdfTextNormalizer.normalize(rawText.replace("\r", "")).trim();
        String[] lines = Arrays.stream(text.split("\n"))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toArray(String[]::new);

        for (int i = 0; i < Math.min(6, lines.length); i++) {
            String line = lines[i].replaceAll("简历|个人简历", "").trim();
            if (CN_NAME.matcher(line).matches()) {
                profile.setFullName(line);
                break;
            }
            Matcher labeled = Pattern.compile("(?:姓名|名字)\\s*[:：]\\s*([\\u4e00-\\u9fa5]{2,4})").matcher(line);
            if (labeled.find()) {
                profile.setFullName(labeled.group(1));
                break;
            }
        }
        if (profile.getFullName() == null && lines.length > 0
                && lines[0].length() <= 20 && !lines[0].contains("：") && !lines[0].contains(":")) {
            profile.setFullName(lines[0]);
        }

        Matcher phone = PHONE.matcher(text);
        if (phone.find()) {
            profile.setPhone(phone.group());
        }
        Matcher email = EMAIL.matcher(text);
        if (email.find()) {
            profile.setEmail(email.group());
        }

        profile.setCity(findLabeled(text, "城市", "所在地", "现居"));
        profile.setCurrentTitle(findLabeled(text, "当前职位", "职位", "岗位"));
        profile.setTargetTitle(findLabeled(text, "目标岗位", "意向岗位", "求职意向"));
        String years = findLabeled(text, "工作年限", "年限");
        if (years != null) {
            Matcher ym = Pattern.compile("(\\d+)").matcher(years);
            if (ym.find()) {
                profile.setYearsOfExperience(Integer.parseInt(ym.group(1)));
            }
        }
        if (profile.getYearsOfExperience() == null) {
            Matcher ym = YEARS.matcher(text);
            if (ym.find()) {
                profile.setYearsOfExperience(Integer.parseInt(ym.group(1)));
            }
        }

        List<String> skills = extractListSection(text, "技能", "专业技能", "技术栈");
        if (!skills.isEmpty()) {
            List<String> flat = new ArrayList<>();
            for (String s : skills) {
                flat.addAll(Arrays.asList(s.split("[,，、/|;；]+")));
            }
            profile.setSkills(flat.stream().map(String::trim).filter(x -> !x.isEmpty() && x.length() < 40).distinct().toList());
        }

        profile.setWorkExperiences(extractWorks(lines));
        profile.setProjects(extractProjects(lines));
        profile.setEducation(extractEducation(lines));

        List<String> summaryLines = extractListSection(text, "个人总结", "自我评价", "职业概述", "简介");
        if (!summaryLines.isEmpty()) {
            profile.setSummary(String.join(" ", summaryLines));
        }

        // 不要默认写成「候选人」——留给质量校验暴露问题
        if (profile.getSummary() == null || profile.getSummary().isBlank()) {
            profile.setSummary(text.length() > 280 ? text.substring(0, 280) + "…" : text);
        }
        return profile;
    }

    private List<ResumeProfile.WorkExperience> extractWorks(String[] lines) {
        List<ResumeProfile.WorkExperience> works = new ArrayList<>();
        boolean in = false;
        ResumeProfile.WorkExperience current = null;
        for (String line : lines) {
            if (isSectionHeader(line, "工作", "工作经历", "实习经历")) {
                in = true;
                continue;
            }
            if (in && isAnySection(line) && !isSectionHeader(line, "工作", "工作经历", "实习经历")) {
                break;
            }
            if (!in) continue;

            if (looksLikeTitleLine(line)) {
                current = new ResumeProfile.WorkExperience();
                parseWorkTitle(line, current);
                works.add(current);
            } else if (current != null) {
                String bullet = line.replaceFirst("^[-•·*]\\s*", "");
                if (!bullet.isBlank()) {
                    current.getHighlights().add(bullet);
                }
            }
        }
        if (works.isEmpty()) {
            for (String line : lines) {
                if (line.contains("|") && (line.contains("工程师") || line.contains("开发") || line.contains("经理"))) {
                    ResumeProfile.WorkExperience work = new ResumeProfile.WorkExperience();
                    parseWorkTitle(line, work);
                    works.add(work);
                }
            }
        }
        return works;
    }

    private List<ResumeProfile.ProjectExperience> extractProjects(String[] lines) {
        List<ResumeProfile.ProjectExperience> projects = new ArrayList<>();
        boolean in = false;
        ResumeProfile.ProjectExperience current = null;
        for (String line : lines) {
            if (isSectionHeader(line, "项目", "项目经历", "项目经验", "核心项目经历")) {
                in = true;
                continue;
            }
            if (in && isAnySection(line) && !isSectionHeader(line, "项目", "项目经历", "项目经验", "核心项目经历")) {
                break;
            }
            if (!in) continue;

            if (looksLikeProjectTitle(line)) {
                current = new ResumeProfile.ProjectExperience();
                current.setName(stripBullet(line).replaceAll("\\s*[|｜].*$", "").trim());
                Matcher period = Pattern.compile("(20\\d{2}[.年/]\\d{0,2}.*?(?:至今|今|20\\d{2}[.年/]\\d{0,2}|))").matcher(line);
                if (period.find()) {
                    current.setPeriod(period.group(1).trim());
                }
                if (line.contains("|") || line.contains("｜")) {
                    String[] parts = line.split("[|｜]");
                    if (parts.length > 1) current.setRole(parts[1].trim());
                }
                projects.add(current);
            } else if (current != null) {
                String body = stripBullet(line);
                if (body.startsWith("技术") || body.toLowerCase().startsWith("tech")) {
                    String stack = body.replaceFirst("^技术栈?\\s*[:：]?\\s*", "");
                    current.setTechStack(Arrays.stream(stack.split("[,，、/|]+"))
                            .map(String::trim).filter(s -> !s.isEmpty()).toList());
                } else if (body.startsWith("项目成果") || body.startsWith("成果")) {
                    current.getAchievements().add(body);
                } else if (current.getDescription() == null || current.getDescription().isBlank()) {
                    current.setDescription(body);
                } else {
                    // 续行粘合：避免把同一段拆成多条碎 bullet
                    List<String> ach = current.getAchievements();
                    if (!ach.isEmpty() && looksLikeContinuation(ach.get(ach.size() - 1), body)) {
                        ach.set(ach.size() - 1, ach.get(ach.size() - 1) + body);
                    } else if (looksLikeContinuation(current.getDescription(), body)
                            && ach.isEmpty()) {
                        current.setDescription(current.getDescription() + body);
                    } else {
                        ach.add(body);
                    }
                }
            }
        }
        return projects;
    }

    private boolean looksLikeContinuation(String prev, String next) {
        if (prev == null || next == null || prev.isBlank() || next.isBlank()) return false;
        if (Pattern.compile("[。！？；;!?…]$").matcher(prev).find()) return false;
        if (next.startsWith("负责") || next.startsWith("参与") || next.startsWith("完成")
                || next.startsWith("主导") || next.startsWith("推动") || next.startsWith("建设")
                || next.startsWith("设计") || next.startsWith("实现") || next.contains("：")
                || next.contains(":")) {
            return false;
        }
        return prev.length() < 120 || !Character.isUpperCase(next.charAt(0));
    }

    private List<ResumeProfile.Education> extractEducation(String[] lines) {
        List<ResumeProfile.Education> list = new ArrayList<>();
        boolean in = false;
        for (String line : lines) {
            if (isSectionHeader(line, "教育", "教育经历", "学历")) {
                in = true;
                continue;
            }
            if (in && isAnySection(line) && !isSectionHeader(line, "教育", "教育经历", "学历")) {
                break;
            }
            if (!in) continue;
            ResumeProfile.Education edu = new ResumeProfile.Education();
            String[] parts = line.split("[|｜·•]");
            if (parts.length > 0) edu.setSchool(parts[0].trim());
            if (parts.length > 1) edu.setDegree(parts[1].trim());
            if (parts.length > 2) edu.setMajor(parts[2].trim());
            list.add(edu);
        }
        return list;
    }

    private void parseWorkTitle(String line, ResumeProfile.WorkExperience work) {
        String[] parts = line.split("[|｜]");
        if (parts.length >= 2) {
            work.setCompany(parts[0].trim());
            work.setTitle(parts[1].trim());
            if (parts.length > 2) {
                String period = parts[2].trim();
                String[] pe = period.split("[-–—至到]");
                if (pe.length > 0) work.setStartDate(pe[0].trim());
                if (pe.length > 1) work.setEndDate(pe[pe.length - 1].trim());
            }
        } else {
            work.setCompany(stripBullet(line));
        }
    }

    private boolean looksLikeTitleLine(String line) {
        return line.contains("|") || line.contains("｜")
                || Pattern.compile("20\\d{2}").matcher(line).find()
                || line.contains("公司") || line.contains("科技") || line.contains("集团");
    }

    private boolean looksLikeProjectTitle(String line) {
        String t = stripBullet(line);
        if (t.length() > 80 || t.length() < 2) return false;
        if (t.startsWith("负责") || t.startsWith("参与") || t.startsWith("完成")
                || t.startsWith("主导") || t.startsWith("推动") || t.startsWith("建设")
                || t.startsWith("设计") || t.startsWith("实现") || t.startsWith("自然语言")
                || t.startsWith("收入") || t.startsWith("架构") || t.startsWith("通用")
                || t.startsWith("业务") || t.startsWith("广告") || t.startsWith("数据")
                || t.startsWith("智能") || t.startsWith("核心模块") || t.startsWith("项目成果")
                || t.startsWith("项目定位") || t.startsWith("日程")) {
            return false;
        }
        // 强信号：分隔符 + 角色/年份，避免把断行碎句当成项目名
        if (t.contains("|") || t.contains("｜")) {
            return t.length() <= 70;
        }
        if (Pattern.compile("20\\d{2}\\s*[.年/]").matcher(t).find() && t.length() <= 55) {
            return true;
        }
        return t.endsWith("项目") && t.length() <= 28;
    }

    private boolean isSectionHeader(String line, String... names) {
        String t = line.replaceAll("[：:＃#\\s]", "");
        for (String n : names) {
            if (t.equals(n) || t.startsWith(n) || t.endsWith(n)) return true;
            // 「核心项目经历」等前缀变体
            if (n.length() >= 2 && t.contains(n) && t.length() <= n.length() + 4) return true;
        }
        return false;
    }

    private boolean isAnySection(String line) {
        String t = line.replaceAll("[：:＃#\\s]", "");
        return SECTION.matcher(t).matches() || t.matches(".*(经历|技能|证书|教育|项目|工作).*") && t.length() <= 12;
    }

    private String stripBullet(String line) {
        return line.replaceFirst("^[-•·*]\\s*", "").trim();
    }

    private String findLabeled(String text, String... labels) {
        for (String label : labels) {
            Pattern p = Pattern.compile(label + "\\s*[:：]\\s*([^\\n]+)");
            Matcher m = p.matcher(text);
            if (m.find()) {
                return m.group(1).trim();
            }
        }
        return null;
    }

    private List<String> extractListSection(String text, String... headers) {
        List<String> result = new ArrayList<>();
        String[] lines = text.split("\n");
        boolean in = false;
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty()) {
                if (in) break;
                continue;
            }
            boolean headerHit = false;
            for (String h : headers) {
                if (line.equals(h) || line.startsWith(h + "：") || line.startsWith(h + ":") || line.equalsIgnoreCase(h)) {
                    headerHit = true;
                    in = true;
                    String after = line.replaceFirst("^" + Pattern.quote(h) + "\\s*[:：]?\\s*", "");
                    if (!after.isEmpty() && !after.equals(line)) {
                        result.add(after);
                    }
                    break;
                }
            }
            if (headerHit) continue;
            if (in) {
                if (isAnySection(line)) break;
                result.add(line.replaceFirst("^[-•·]\\s*", ""));
            }
        }
        return result;
    }
}

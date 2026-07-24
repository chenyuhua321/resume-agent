package com.jianli.resumeagent.service;

import com.jianli.resumeagent.domain.ResumeProfile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

@Service
public class ResumeExportService {

    private static final Logger log = LoggerFactory.getLogger(ResumeExportService.class);

    private final PdfGenerateService pdfGenerateService;
    private final Path pdfDir;

    public ResumeExportService(PdfGenerateService pdfGenerateService, Path pdfDir) {
        this.pdfGenerateService = pdfGenerateService;
        this.pdfDir = pdfDir;
    }

    public Path export(String sessionId, ResumeProfile resume, String format) {
        return export(sessionId, resume, format, "classic", null);
    }

    public Path export(String sessionId, ResumeProfile resume, String format, String template) {
        return export(sessionId, resume, format, template, null);
    }

    public Path export(String sessionId, ResumeProfile resume, String format, String template,
                       List<String> sectionOrder) {
        String fmt = format == null ? "pdf" : format.trim().toLowerCase();
        log.info("[EXPORT] session={} format={} template={} sections={}",
                sessionId, fmt, template, sectionOrder == null ? 0 : sectionOrder.size());
        return switch (fmt) {
            case "md", "markdown" -> writeText(sessionId, "md", toMarkdown(resume, sectionOrder));
            case "doc", "docx", "word" -> writeText(sessionId, "doc", toWordHtml(resume, sectionOrder));
            case "pdf" -> pdfGenerateService.generate(sessionId, resume, template, sectionOrder);
            default -> throw new IllegalArgumentException("不支持的导出格式: " + format + "（支持 pdf/md/doc）");
        };
    }

    public String toMarkdown(ResumeProfile r) {
        return toMarkdown(r, null);
    }

    public String toMarkdown(ResumeProfile r, List<String> sectionOrder) {
        StringBuilder sb = new StringBuilder();
        sb.append("# ").append(nullTo(r.getFullName(), "候选人")).append("\n\n");
        List<String> meta = new ArrayList<>();
        if (notBlank(r.getPhone())) meta.add(r.getPhone());
        if (notBlank(r.getEmail())) meta.add(r.getEmail());
        if (notBlank(r.getCity())) meta.add(r.getCity());
        if (notBlank(r.getCurrentTitle())) meta.add("当前：" + r.getCurrentTitle());
        if (r.getYearsOfExperience() != null) meta.add(r.getYearsOfExperience() + "年经验");
        if (!meta.isEmpty()) sb.append(String.join(" · ", meta)).append("\n\n");
        if (notBlank(r.getTargetTitle())) {
            sb.append("**求职意向：** ").append(r.getTargetTitle()).append("\n\n");
        }

        List<String> order = (sectionOrder == null || sectionOrder.isEmpty())
                ? ResumeSectionOrder.defaultOrder() : sectionOrder;
        for (String section : order) {
            appendMarkdownSection(sb, r, section);
        }
        return sb.toString();
    }

    private void appendMarkdownSection(StringBuilder sb, ResumeProfile r, String section) {
        String key = ResumeSectionOrder.canonicalize(section);
        switch (key) {
            case "个人优势" -> {
                if (notBlank(r.getSummary())) {
                    sb.append("## 个人优势\n\n").append(r.getSummary()).append("\n\n");
                }
            }
            case "专业技能" -> {
                if (r.getSkills() != null && !r.getSkills().isEmpty()) {
                    sb.append("## 专业技能\n\n").append(String.join(" · ", r.getSkills())).append("\n\n");
                }
            }
            case "工作经历" -> {
                if (r.getWorkExperiences() != null && !r.getWorkExperiences().isEmpty()) {
                    sb.append("## 工作经历\n\n");
                    for (ResumeProfile.WorkExperience w : r.getWorkExperiences()) {
                        sb.append("### ").append(join(" · ", w.getCompany(), w.getTitle())).append("\n\n");
                        String period = join(" - ", w.getStartDate(), w.getEndDate());
                        if (notBlank(period)) sb.append(period).append("\n\n");
                        if (w.getHighlights() != null) {
                            for (String h : w.getHighlights()) sb.append("- ").append(h).append("\n");
                            sb.append("\n");
                        }
                    }
                }
            }
            case "项目经历" -> {
                if (r.getProjects() != null && !r.getProjects().isEmpty()) {
                    sb.append("## 项目经历\n\n");
                    for (ResumeProfile.ProjectExperience p : r.getProjects()) {
                        sb.append("### ").append(join(" · ", p.getName(), p.getRole())).append("\n\n");
                        if (notBlank(p.getPeriod())) sb.append(p.getPeriod()).append("\n\n");
                        if (notBlank(p.getDescription())) sb.append(p.getDescription()).append("\n\n");
                        if (p.getAchievements() != null) {
                            for (String a : p.getAchievements()) sb.append("- ").append(a).append("\n");
                            sb.append("\n");
                        }
                        if (p.getTechStack() != null && !p.getTechStack().isEmpty()) {
                            sb.append("技术栈：").append(String.join(", ", p.getTechStack())).append("\n\n");
                        }
                    }
                }
            }
            case "教育经历" -> {
                if (r.getEducation() != null && !r.getEducation().isEmpty()) {
                    sb.append("## 教育经历\n\n");
                    for (ResumeProfile.Education e : r.getEducation()) {
                        sb.append("- ").append(join(" · ", e.getSchool(), e.getDegree(), e.getMajor()));
                        String period = join(" - ", e.getStartDate(), e.getEndDate());
                        if (notBlank(period)) sb.append("（").append(period).append("）");
                        sb.append("\n");
                    }
                    sb.append("\n");
                }
            }
            case "证书" -> {
                if (r.getCertificates() != null && !r.getCertificates().isEmpty()) {
                    sb.append("## 证书\n\n").append(String.join(" · ", r.getCertificates())).append("\n");
                }
            }
            default -> {
            }
        }
    }

    public String toWordHtml(ResumeProfile r) {
        return toWordHtml(r, null);
    }

    public String toWordHtml(ResumeProfile r, List<String> sectionOrder) {
        String md = toMarkdown(r, sectionOrder);
        String body = md
                .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\n\n", "</p><p>")
                .replace("\n", "<br/>");
        return """
                <html xmlns:o="urn:schemas-microsoft-com:office:office"
                      xmlns:w="urn:schemas-microsoft-com:office:word"
                      xmlns="http://www.w3.org/TR/REC-html40">
                <head><meta charset="utf-8"><title>简历</title>
                <style>
                body{font-family:Microsoft YaHei,SimSun,sans-serif;font-size:11pt;line-height:1.5;}
                h1{font-size:20pt;} h2{font-size:14pt;border-bottom:1px solid #333;} h3{font-size:12pt;}
                </style></head><body><p>%s</p></body></html>
                """.formatted(body);
    }

    /** 在线预览用的浅色排版 HTML（嵌入前端 iframe/div） */
    public String toPreviewHtml(ResumeProfile r, List<String> sectionOrder) {
        String md = toMarkdown(r, sectionOrder);
        String body = renderMarkdownLite(md);
        return """
                <!DOCTYPE html><html><head><meta charset="utf-8">
                <style>
                body{margin:0;padding:28px 32px;font-family:"Noto Sans SC","PingFang SC","Microsoft YaHei",sans-serif;
                  color:#1a1a1a;background:#fff;line-height:1.65;font-size:13.5px;}
                h1{font-size:26px;margin:0 0 8px;font-weight:700;letter-spacing:0.5px;}
                h2{font-size:15px;margin:22px 0 8px;padding-bottom:4px;border-bottom:1.5px solid #222;font-weight:700;}
                h3{font-size:13.5px;margin:12px 0 4px;font-weight:650;}
                p{margin:0 0 8px;} ul{margin:4px 0 10px;padding-left:1.2em;} li{margin:3px 0;}
                .meta{color:#555;margin-bottom:6px;} .intent{color:#1f4e79;margin-bottom:12px;}
                </style></head><body>%s</body></html>
                """.formatted(body);
    }

    private String renderMarkdownLite(String md) {
        if (md == null || md.isBlank()) return "";
        StringBuilder html = new StringBuilder();
        String[] lines = md.split("\n", -1);
        boolean inList = false;
        for (String raw : lines) {
            String line = raw;
            if (line.startsWith("# ")) {
                closeList(html, inList); inList = false;
                html.append("<h1>").append(esc(line.substring(2))).append("</h1>");
            } else if (line.startsWith("## ")) {
                closeList(html, inList); inList = false;
                html.append("<h2>").append(esc(line.substring(3))).append("</h2>");
            } else if (line.startsWith("### ")) {
                closeList(html, inList); inList = false;
                html.append("<h3>").append(esc(line.substring(4))).append("</h3>");
            } else if (line.startsWith("- ")) {
                if (!inList) { html.append("<ul>"); inList = true; }
                html.append("<li>").append(inlineMd(line.substring(2))).append("</li>");
            } else if (line.isBlank()) {
                closeList(html, inList); inList = false;
            } else if (line.startsWith("**求职意向")) {
                closeList(html, inList); inList = false;
                html.append("<p class=\"intent\">").append(inlineMd(line)).append("</p>");
            } else if (!line.startsWith("#") && html.indexOf("<h1>") >= 0 && html.indexOf("<h2>") < 0
                    && !line.contains("求职意向")) {
                closeList(html, inList); inList = false;
                // 首屏 meta
                if (html.indexOf("class=\"meta\"") < 0) {
                    html.append("<p class=\"meta\">").append(esc(line)).append("</p>");
                } else {
                    html.append("<p>").append(inlineMd(line)).append("</p>");
                }
            } else {
                closeList(html, inList); inList = false;
                html.append("<p>").append(inlineMd(line)).append("</p>");
            }
        }
        closeList(html, inList);
        return html.toString();
    }

    private void closeList(StringBuilder html, boolean inList) {
        if (inList) html.append("</ul>");
    }

    private String inlineMd(String s) {
        String t = esc(s);
        return t.replaceAll("\\*\\*(.+?)\\*\\*", "<strong>$1</strong>");
    }

    private String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private Path writeText(String sessionId, String ext, String content) {
        try {
            Files.createDirectories(pdfDir);
            Path out = pdfDir.resolve(sessionId + "." + ext);
            Files.writeString(out, content, StandardCharsets.UTF_8);
            return out;
        } catch (Exception ex) {
            log.error("export {} failed", ext, ex);
            throw new IllegalStateException("导出失败: " + ex.getMessage(), ex);
        }
    }

    private boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    private String nullTo(String s, String d) {
        return notBlank(s) ? s : d;
    }

    private String join(String sep, String... parts) {
        List<String> list = new ArrayList<>();
        for (String p : parts) if (notBlank(p)) list.add(p.trim());
        return String.join(sep, list);
    }
}

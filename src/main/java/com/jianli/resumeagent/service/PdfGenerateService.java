package com.jianli.resumeagent.service;

import com.jianli.resumeagent.domain.ResumeProfile;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.awt.Color;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

@Service
public class PdfGenerateService {

    private static final Logger log = LoggerFactory.getLogger(PdfGenerateService.class);

    private static final List<Path> SYSTEM_FONT_CANDIDATES = List.of(
            Path.of("/Library/Fonts/Arial Unicode.ttf"),
            Path.of("/System/Library/Fonts/Supplemental/Arial Unicode.ttf"),
            Path.of("/System/Library/Fonts/PingFang.ttc"),
            Path.of("/System/Library/Fonts/STHeiti Light.ttc")
    );

    private final Path pdfDir;

    public PdfGenerateService(Path pdfDir) {
        this.pdfDir = pdfDir;
    }

    public Path generate(String sessionId, ResumeProfile resume) {
        return generate(sessionId, resume, "classic", null);
    }

    public Path generate(String sessionId, ResumeProfile resume, String template) {
        return generate(sessionId, resume, template, null);
    }

    public Path generate(String sessionId, ResumeProfile resume, String template, List<String> sectionOrder) {
        if (resume == null) {
            throw new IllegalArgumentException("简历内容为空，无法生成 PDF");
        }
        TemplateStyle style = TemplateStyle.from(template);
        List<String> order = (sectionOrder == null || sectionOrder.isEmpty())
                ? ResumeSectionOrder.defaultOrder() : sectionOrder;
        log.info("[PDF] generate session={} template={} name={} sections={}",
                sessionId, style.id, resume.getFullName(), order);
        try {
            Files.createDirectories(pdfDir);
            Path out = pdfDir.resolve(sessionId + "-" + style.id + ".pdf");

            try (PDDocument doc = new PDDocument()) {
                PDType0Font font = loadFont(doc);
                Writer writer = new Writer(doc, font, style);
                writer.writeHeader(resume);
                for (String section : order) {
                    writeSection(writer, resume, section, style);
                }
                writer.close();
                doc.save(out.toFile());
            }
            log.info("[PDF] saved {}", out.toAbsolutePath());
            return out;
        } catch (Exception ex) {
            log.error("[PDF] generation failed", ex);
            throw new IllegalStateException("PDF 生成失败: " + ex.getMessage(), ex);
        }
    }

    private void writeSection(Writer writer, ResumeProfile resume, String section, TemplateStyle style) throws Exception {
        String key = ResumeSectionOrder.canonicalize(section);
        switch (key) {
            case "个人优势" -> {
                if (notBlank(resume.getSummary())) {
                    writer.section("个人优势", List.of(resume.getSummary()));
                }
            }
            case "专业技能" -> {
                if (resume.getSkills() != null && !resume.getSkills().isEmpty()) {
                    writer.section("专业技能", List.of(String.join(" · ", resume.getSkills())));
                }
            }
            case "工作经历" -> {
                if (resume.getWorkExperiences() != null && !resume.getWorkExperiences().isEmpty()) {
                    List<String> lines = new ArrayList<>();
                    for (ResumeProfile.WorkExperience work : resume.getWorkExperiences()) {
                        if (style.originalLayout) {
                            lines.add(joinNonBlank("  ",
                                    joinNonBlank(" · ", work.getCompany(), work.getTitle()),
                                    joinNonBlank(" - ", work.getStartDate(), work.getEndDate())));
                        } else {
                            lines.add("【" + joinNonBlank(" · ", work.getCompany(), work.getTitle()) + "】");
                            String period = joinNonBlank(" - ", work.getStartDate(), work.getEndDate());
                            if (notBlank(period)) lines.add(period);
                        }
                        if (work.getHighlights() != null) {
                            for (String h : work.getHighlights()) lines.add("• " + h);
                        }
                        lines.add("");
                    }
                    writer.section("工作经历", lines);
                }
            }
            case "项目经历" -> {
                if (resume.getProjects() != null && !resume.getProjects().isEmpty()) {
                    List<String> lines = new ArrayList<>();
                    for (ResumeProfile.ProjectExperience p : resume.getProjects()) {
                        if (style.originalLayout) {
                            // 贴近中文简历常见写法：项目名 时间｜角色
                            String title = joinNonBlank(" ", p.getName(), p.getPeriod());
                            if (notBlank(p.getRole())) {
                                title = joinNonBlank("｜", title, p.getRole());
                            }
                            lines.add(title);
                        } else {
                            lines.add("【" + joinNonBlank(" · ", p.getName(), p.getRole()) + "】");
                            if (notBlank(p.getPeriod())) lines.add(p.getPeriod());
                        }
                        if (notBlank(p.getDescription())) lines.add(p.getDescription());
                        if (p.getAchievements() != null) {
                            for (String a : p.getAchievements()) lines.add("• " + a);
                        }
                        if (p.getTechStack() != null && !p.getTechStack().isEmpty()) {
                            lines.add("技术栈：" + String.join(", ", p.getTechStack()));
                        }
                        lines.add("");
                    }
                    writer.section("项目经历", lines);
                }
            }
            case "教育经历" -> {
                if (resume.getEducation() != null && !resume.getEducation().isEmpty()) {
                    List<String> lines = new ArrayList<>();
                    for (ResumeProfile.Education edu : resume.getEducation()) {
                        lines.add(joinNonBlank(" · ", edu.getSchool(), edu.getDegree(), edu.getMajor()));
                        String period = joinNonBlank(" - ", edu.getStartDate(), edu.getEndDate());
                        if (notBlank(period)) lines.add(period);
                        lines.add("");
                    }
                    writer.section("教育经历", lines);
                }
            }
            case "证书" -> {
                if (resume.getCertificates() != null && !resume.getCertificates().isEmpty()) {
                    writer.section("证书", List.of(String.join(" · ", resume.getCertificates())));
                }
            }
            default -> {
            }
        }
    }

    private PDType0Font loadFont(PDDocument doc) throws Exception {
        ClassPathResource ttf = new ClassPathResource("fonts/NotoSansSC-Regular.ttf");
        if (ttf.exists()) {
            try (InputStream in = ttf.getInputStream()) {
                return PDType0Font.load(doc, in);
            }
        }
        for (Path candidate : SYSTEM_FONT_CANDIDATES) {
            if (Files.exists(candidate) && candidate.toString().endsWith(".ttf")) {
                return PDType0Font.load(doc, candidate.toFile());
            }
        }
        throw new IllegalStateException("未找到可用中文字体，请放置 fonts/NotoSansSC-Regular.ttf");
    }

    private static class Writer {
        private final PDDocument doc;
        private final PDType0Font font;
        private final TemplateStyle style;
        private PDPage page;
        private PDPageContentStream cs;
        private float y;
        private final float marginLeft;
        private final float marginRight;
        private final float marginTop;
        private final float marginBottom;
        private final float contentWidth;

        Writer(PDDocument doc, PDType0Font font, TemplateStyle style) throws Exception {
            this.doc = doc;
            this.font = font;
            this.style = style;
            this.marginLeft = style.marginLeft;
            this.marginRight = 48;
            this.marginTop = 48;
            this.marginBottom = 48;
            newPage();
            this.contentWidth = page.getMediaBox().getWidth() - marginLeft - marginRight;
        }

        void writeHeader(ResumeProfile resume) throws Exception {
            if (style.drawAccentBar) {
                cs.setNonStrokingColor(rgb(style.accent));
                cs.addRect(0, 0, 10, page.getMediaBox().getHeight());
                cs.fill();
            }
            y = writeLine(style.nameSize, marginLeft, y, nullTo(resume.getFullName(), "候选人"), true);
            y -= style.compact ? 2 : 6;
            if (notBlank(resume.getTargetTitle())) {
                cs.setNonStrokingColor(rgb(style.accent));
                y = writeWrapped(style.bodySize + 1, marginLeft, y,
                        "求职意向：" + resume.getTargetTitle(), contentWidth, style.leading);
                cs.setNonStrokingColor(rgb(style.text));
                y -= 2;
            }
            String meta = joinNonBlank("  ·  ",
                    resume.getPhone(), resume.getEmail(), resume.getCity(),
                    resume.getCurrentTitle() == null ? null : "当前：" + resume.getCurrentTitle(),
                    resume.getYearsOfExperience() == null ? null : resume.getYearsOfExperience() + "年经验");
            cs.setNonStrokingColor(rgb(style.muted));
            y = writeWrapped(style.bodySize, marginLeft, y, meta, contentWidth, style.leading);
            cs.setNonStrokingColor(rgb(style.text));
            y -= style.compact ? 6 : 10;
            // divider
            cs.setStrokingColor(rgb(style.accent));
            cs.setLineWidth(style.compact ? 0.8f : 1.2f);
            cs.moveTo(marginLeft, y);
            cs.lineTo(marginLeft + contentWidth, y);
            cs.stroke();
            y -= style.compact ? 8 : 12;
        }

        void section(String title, List<String> lines) throws Exception {
            ensureSpace(style.sectionSize + style.leading * 2);
            cs.setNonStrokingColor(rgb(style.accent));
            y = writeLine(style.sectionSize, marginLeft, y, title, true);
            cs.setStrokingColor(rgb(style.line));
            cs.setLineWidth(0.6f);
            cs.moveTo(marginLeft, y + 2);
            cs.lineTo(marginLeft + contentWidth, y + 2);
            cs.stroke();
            y -= style.compact ? 4 : 6;
            cs.setNonStrokingColor(rgb(style.text));
            for (String line : lines) {
                if (line == null || line.isBlank()) {
                    y -= style.compact ? 4 : 6;
                    continue;
                }
                ensureSpace(style.leading * 2);
                y = writeWrapped(style.bodySize, marginLeft, y, line, contentWidth, style.leading);
            }
            y -= style.compact ? 4 : 8;
        }

        private void ensureSpace(float need) throws Exception {
            if (y - need < marginBottom) {
                newPage();
                if (style.drawAccentBar) {
                    cs.setNonStrokingColor(rgb(style.accent));
                    cs.addRect(0, 0, 10, page.getMediaBox().getHeight());
                    cs.fill();
                    cs.setNonStrokingColor(rgb(style.text));
                }
            }
        }

        private void newPage() throws Exception {
            if (cs != null) cs.close();
            page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            cs = new PDPageContentStream(doc, page);
            y = page.getMediaBox().getHeight() - marginTop;
        }

        private float writeLine(float size, float x, float y, String text, boolean boldish) throws Exception {
            return writeWrapped(size, x, y, text, contentWidth, size + (boldish ? 6 : 4));
        }

        private float writeWrapped(float size, float x, float y, String text, float maxWidth, float leading) throws Exception {
            if (text == null || text.isBlank()) return y;
            for (String line : wrap(size, text, maxWidth)) {
                ensureSpace(leading);
                cs.beginText();
                cs.setFont(font, size);
                cs.newLineAtOffset(x, y);
                cs.showText(sanitize(line));
                cs.endText();
                y -= leading;
            }
            return y;
        }

        private List<String> wrap(float size, String text, float maxWidth) throws Exception {
            List<String> lines = new ArrayList<>();
            StringBuilder current = new StringBuilder();
            for (int i = 0; i < text.length(); ) {
                int cp = text.codePointAt(i);
                String ch = new String(Character.toChars(cp));
                String trial = current + ch;
                float w = font.getStringWidth(sanitize(trial)) / 1000f * size;
                if (w > maxWidth && current.length() > 0) {
                    lines.add(current.toString());
                    current = new StringBuilder(ch);
                } else {
                    current.append(ch);
                }
                i += Character.charCount(cp);
            }
            if (current.length() > 0) lines.add(current.toString());
            return lines;
        }

        void close() throws Exception {
            if (cs != null) cs.close();
        }
    }

    private enum TemplateStyle {
        CLASSIC("classic", new Color(0x1A1A1A), new Color(0x222222), new Color(0x555555), new Color(0xCCCCCC),
                false, 48, 20, 12, 10, 14, false, false),
        MODERN("modern", new Color(0x1F4E79), new Color(0x1A1A1A), new Color(0x5A6A7A), new Color(0xD0D7DE),
                true, 56, 22, 12, 10, 14, false, false),
        COMPACT("compact", new Color(0x333333), new Color(0x222222), new Color(0x666666), new Color(0xDDDDDD),
                false, 42, 16, 11, 9, 12, true, false),
        // 原版式：贴近中文简历 PDF 常见排版（章节顺序来自用户简历/模板）
        ORIGINAL("original", new Color(0x222222), new Color(0x1A1A1A), new Color(0x555555), new Color(0xBBBBBB),
                false, 50, 18, 12, 10, 13, true, true);

        final String id;
        final Color accent;
        final Color text;
        final Color muted;
        final Color line;
        final boolean drawAccentBar;
        final float marginLeft;
        final float nameSize;
        final float sectionSize;
        final float bodySize;
        final float leading;
        final boolean compact;
        final boolean originalLayout;

        TemplateStyle(String id, Color accent, Color text, Color muted, Color line,
                      boolean drawAccentBar, float marginLeft, float nameSize, float sectionSize,
                      float bodySize, float leading, boolean compact, boolean originalLayout) {
            this.id = id;
            this.accent = accent;
            this.text = text;
            this.muted = muted;
            this.line = line;
            this.drawAccentBar = drawAccentBar;
            this.marginLeft = marginLeft;
            this.nameSize = nameSize;
            this.sectionSize = sectionSize;
            this.bodySize = bodySize;
            this.leading = leading;
            this.compact = compact;
            this.originalLayout = originalLayout;
        }

        static TemplateStyle from(String name) {
            if (name == null) return CLASSIC;
            return switch (name.trim().toLowerCase()) {
                case "modern", "现代" -> MODERN;
                case "compact", "紧凑" -> COMPACT;
                case "original", "custom", "template", "原版式", "模板" -> ORIGINAL;
                default -> CLASSIC;
            };
        }
    }

    private static PDColor rgb(Color c) {
        return new PDColor(new float[]{c.getRed() / 255f, c.getGreen() / 255f, c.getBlue() / 255f}, PDDeviceRGB.INSTANCE);
    }

    private static String sanitize(String text) {
        return text.replace("\t", " ").replace("\r", " ").replace("\n", " ");
    }

    private static String nullTo(String value, String fallback) {
        return notBlank(value) ? value : fallback;
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private static String joinNonBlank(String sep, String... parts) {
        List<String> list = new ArrayList<>();
        for (String p : parts) {
            if (notBlank(p)) list.add(p.trim());
        }
        return String.join(sep, list);
    }
}

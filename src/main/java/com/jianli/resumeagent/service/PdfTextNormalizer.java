package com.jianli.resumeagent.service;

import java.util.regex.Pattern;

/**
 * 修复 PDF 抽字硬断行：把「推动职位\\n发布由…」粘回完整句，并去掉页眉页脚噪声。
 * 不改写语义，只做排版修复。
 */
public final class PdfTextNormalizer {

    private static final Pattern PAGE_FOOTER = Pattern.compile(
            "(?m)^.{0,48}[·•｜|]\\s*\\d{1,3}\\s*$");
    private static final Pattern PAGE_NUM = Pattern.compile("(?m)^\\s*\\d{1,3}\\s*/\\s*\\d{1,3}\\s*$");
    private static final Pattern SECTION = Pattern.compile(
            "^(个人总结|自我评价|职业概述|教育|教育经历|工作|工作经历|实习经历|项目|项目经历|项目经验|核心项目经历|"
                    + "专业技能|技能|技术栈|证书|获奖|基本信息|联系方式).{0,6}$");
    private static final Pattern YEAR_TITLE = Pattern.compile("20\\d{2}\\s*[.年/]");
    private static final Pattern END_PUNCT = Pattern.compile("[。！？；;!?…]$");

    private PdfTextNormalizer() {
    }

    public static String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            return raw == null ? "" : raw.trim();
        }
        String text = raw.replace("\r\n", "\n").replace('\r', '\n');
        text = PAGE_FOOTER.matcher(text).replaceAll("");
        text = PAGE_NUM.matcher(text).replaceAll("");

        String[] lines = text.split("\n", -1);
        StringBuilder out = new StringBuilder(text.length());
        StringBuilder para = new StringBuilder();

        for (String line : lines) {
            String t = line.strip();
            if (t.isEmpty()) {
                flush(out, para);
                if (out.length() > 0 && out.charAt(out.length() - 1) != '\n') {
                    out.append('\n');
                }
                continue;
            }
            if (isStructural(t)) {
                flush(out, para);
                out.append(t).append('\n');
                continue;
            }
            if (para.length() == 0) {
                para.append(t);
            } else if (shouldJoin(para, t)) {
                appendJoined(para, t);
            } else {
                flush(out, para);
                para.append(t);
            }
        }
        flush(out, para);
        return out.toString().replaceAll("\\n{3,}", "\n\n").trim();
    }

    private static void flush(StringBuilder out, StringBuilder para) {
        if (para.length() == 0) {
            return;
        }
        out.append(para).append('\n');
        para.setLength(0);
    }

    private static void appendJoined(StringBuilder para, String next) {
        char last = para.charAt(para.length() - 1);
        char first = next.charAt(0);
        if (isCjk(last) || isCjk(first) || last == '，' || last == '、' || last == '：' || last == ':') {
            para.append(next);
        } else if (Character.isWhitespace(last) || Character.isWhitespace(first)) {
            para.append(next.stripLeading());
        } else {
            para.append(' ').append(next);
        }
    }

    private static boolean shouldJoin(StringBuilder para, String next) {
        String prev = para.toString();
        if (END_PUNCT.matcher(prev).find()) {
            return false;
        }
        if (looksLikeBullet(next) || isStructural(next)) {
            return false;
        }
        // 上一行很短且像标题，不粘
        if (prev.length() <= 40 && (prev.contains("｜") || prev.contains("|") || YEAR_TITLE.matcher(prev).find())) {
            return false;
        }
        return true;
    }

    private static boolean isStructural(String line) {
        String t = line.replaceAll("[：:＃#\\s]", "");
        if (SECTION.matcher(t).matches()) {
            return true;
        }
        if (t.length() <= 14 && (t.endsWith("经历") || t.endsWith("技能") || t.endsWith("证书"))) {
            return true;
        }
        // 项目/工作标题行：含分隔符 + 年份，或「xxx｜角色」
        if ((line.contains("｜") || line.contains("|")) && (YEAR_TITLE.matcher(line).find() || line.length() <= 60)) {
            return true;
        }
        return false;
    }

    private static boolean looksLikeBullet(String line) {
        return line.startsWith("-") || line.startsWith("•") || line.startsWith("·") || line.startsWith("*")
                || line.startsWith("（") || line.matches("^\\d+[、.．)].*");
    }

    private static boolean isCjk(char c) {
        Character.UnicodeBlock block = Character.UnicodeBlock.of(c);
        return block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                || block == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
                || block == Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION
                || block == Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS;
    }
}

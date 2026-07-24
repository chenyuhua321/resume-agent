package com.jianli.resumeagent.service;

import com.jianli.resumeagent.domain.ResumeProfile;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class ResumeDiffService {

    private static final Pattern NUM = Pattern.compile("\\d+(?:\\.\\d+)?%?");

    private final ResumeExportService resumeExportService;

    public ResumeDiffService(ResumeExportService resumeExportService) {
        this.resumeExportService = resumeExportService;
    }

    public DiffResult diff(ResumeProfile original, ResumeProfile current, List<String> sectionOrder) {
        DiffResult result = new DiffResult();
        if (original == null) original = new ResumeProfile();
        if (current == null) current = new ResumeProfile();

        result.changes.addAll(fieldChange("姓名", original.getFullName(), current.getFullName()));
        result.changes.addAll(fieldChange("电话", original.getPhone(), current.getPhone()));
        result.changes.addAll(fieldChange("邮箱", original.getEmail(), current.getEmail()));
        result.changes.addAll(fieldChange("城市", original.getCity(), current.getCity()));
        result.changes.addAll(fieldChange("当前职位", original.getCurrentTitle(), current.getCurrentTitle()));
        result.changes.addAll(fieldChange("求职意向", original.getTargetTitle(), current.getTargetTitle()));
        result.changes.addAll(fieldChange("工作年限",
                original.getYearsOfExperience() == null ? null : String.valueOf(original.getYearsOfExperience()),
                current.getYearsOfExperience() == null ? null : String.valueOf(current.getYearsOfExperience())));
        result.changes.addAll(fieldChange("个人优势", original.getSummary(), current.getSummary()));
        result.changes.addAll(listChange("技能", original.getSkills(), current.getSkills()));
        result.changes.addAll(listChange("证书", original.getCertificates(), current.getCertificates()));
        result.changes.addAll(diffWorks(original.getWorkExperiences(), current.getWorkExperiences()));
        result.changes.addAll(diffProjects(original.getProjects(), current.getProjects()));

        result.changedCount = (int) result.changes.stream().filter(c -> !"unchanged".equals(c.status)).count();
        result.warnings = detectFactWarnings(original, current);
        result.originalMarkdown = resumeExportService.toMarkdown(original, sectionOrder);
        result.currentMarkdown = resumeExportService.toMarkdown(current, sectionOrder);
        result.lineDiff = lineDiff(result.originalMarkdown, result.currentMarkdown);
        return result;
    }

    private List<Change> fieldChange(String path, String before, String after) {
        List<Change> list = new ArrayList<>();
        String b = blankToEmpty(before);
        String a = blankToEmpty(after);
        if (b.equals(a)) {
            if (!b.isEmpty()) {
                list.add(Change.unchanged(path, b, a));
            }
            return list;
        }
        if (b.isEmpty()) {
            list.add(Change.added(path, a));
        } else if (a.isEmpty()) {
            list.add(Change.removed(path, b));
        } else {
            list.add(Change.changed(path, b, a));
        }
        return list;
    }

    private List<Change> listChange(String path, List<String> before, List<String> after) {
        String b = before == null || before.isEmpty() ? "" : String.join(" · ", before);
        String a = after == null || after.isEmpty() ? "" : String.join(" · ", after);
        return fieldChange(path, b, a);
    }

    private List<Change> diffWorks(List<ResumeProfile.WorkExperience> before,
                                   List<ResumeProfile.WorkExperience> after) {
        List<Change> out = new ArrayList<>();
        Map<String, ResumeProfile.WorkExperience> bMap = new LinkedHashMap<>();
        Map<String, ResumeProfile.WorkExperience> aMap = new LinkedHashMap<>();
        if (before != null) {
            for (int i = 0; i < before.size(); i++) {
                ResumeProfile.WorkExperience w = before.get(i);
                bMap.put(workKey(w, i), w);
            }
        }
        if (after != null) {
            for (int i = 0; i < after.size(); i++) {
                ResumeProfile.WorkExperience w = after.get(i);
                aMap.put(workKey(w, i), w);
            }
        }
        for (Map.Entry<String, ResumeProfile.WorkExperience> e : bMap.entrySet()) {
            if (!aMap.containsKey(e.getKey()) && findWork(aMap, e.getValue()) == null) {
                out.add(Change.removed("工作经历/" + labelWork(e.getValue()), summarizeWork(e.getValue())));
            }
        }
        for (Map.Entry<String, ResumeProfile.WorkExperience> e : aMap.entrySet()) {
            ResumeProfile.WorkExperience matched = findWork(bMap, e.getValue());
            if (matched == null) {
                out.add(Change.added("工作经历/" + labelWork(e.getValue()), summarizeWork(e.getValue())));
            } else {
                String b = summarizeWork(matched);
                String a = summarizeWork(e.getValue());
                if (!b.equals(a)) {
                    out.add(Change.changed("工作经历/" + labelWork(e.getValue()), b, a));
                }
            }
        }
        return out;
    }

    private List<Change> diffProjects(List<ResumeProfile.ProjectExperience> before,
                                      List<ResumeProfile.ProjectExperience> after) {
        List<Change> out = new ArrayList<>();
        Map<String, ResumeProfile.ProjectExperience> bMap = new LinkedHashMap<>();
        Map<String, ResumeProfile.ProjectExperience> aMap = new LinkedHashMap<>();
        if (before != null) {
            for (int i = 0; i < before.size(); i++) {
                bMap.put(projectKey(before.get(i), i), before.get(i));
            }
        }
        if (after != null) {
            for (int i = 0; i < after.size(); i++) {
                aMap.put(projectKey(after.get(i), i), after.get(i));
            }
        }
        for (Map.Entry<String, ResumeProfile.ProjectExperience> e : bMap.entrySet()) {
            if (findProject(aMap, e.getValue()) == null) {
                out.add(Change.removed("项目经历/" + labelProject(e.getValue()), summarizeProject(e.getValue())));
            }
        }
        for (Map.Entry<String, ResumeProfile.ProjectExperience> e : aMap.entrySet()) {
            ResumeProfile.ProjectExperience matched = findProject(bMap, e.getValue());
            if (matched == null) {
                out.add(Change.added("项目经历/" + labelProject(e.getValue()), summarizeProject(e.getValue())));
            } else {
                String b = summarizeProject(matched);
                String a = summarizeProject(e.getValue());
                if (!b.equals(a)) {
                    out.add(Change.changed("项目经历/" + labelProject(e.getValue()), b, a));
                }
            }
        }
        return out;
    }

    private List<String> detectFactWarnings(ResumeProfile original, ResumeProfile current) {
        List<String> warnings = new ArrayList<>();
        String origBlob = blob(original);
        if (current.getProjects() != null) {
            for (ResumeProfile.ProjectExperience p : current.getProjects()) {
                String name = blankToEmpty(p.getName());
                if (!name.isEmpty() && !origBlob.contains(name.replaceAll("\\s+", "").substring(0, Math.min(6, name.length())))
                        && !containsLoose(origBlob, name)) {
                    warnings.add("疑似新增项目：「" + name + "」，请确认原文确有此经历");
                }
            }
        }
        List<String> newNums = new ArrayList<>();
        Matcher m = NUM.matcher(blob(current));
        while (m.find()) {
            String n = m.group();
            if (!origBlob.contains(n) && n.length() >= 2) {
                newNums.add(n);
            }
        }
        if (!newNums.isEmpty()) {
            warnings.add("疑似新增数字：" + String.join("、", newNums.stream().distinct().limit(8).toList())
                    + "（请对照原文，避免编造量化结果）");
        }
        return warnings;
    }

    private boolean containsLoose(String blob, String name) {
        String compact = name.replaceAll("\\s+", "");
        if (compact.length() < 2) return true;
        String key = compact.length() > 8 ? compact.substring(0, 8) : compact;
        return blob.replaceAll("\\s+", "").contains(key);
    }

    private List<LineDiff> lineDiff(String left, String right) {
        String[] a = (left == null ? "" : left).split("\n", -1);
        String[] b = (right == null ? "" : right).split("\n", -1);
        int n = a.length;
        int m = b.length;
        int[][] dp = new int[n + 1][m + 1];
        for (int i = n - 1; i >= 0; i--) {
            for (int j = m - 1; j >= 0; j--) {
                if (Objects.equals(a[i], b[j])) {
                    dp[i][j] = dp[i + 1][j + 1] + 1;
                } else {
                    dp[i][j] = Math.max(dp[i + 1][j], dp[i][j + 1]);
                }
            }
        }
        List<LineDiff> lines = new ArrayList<>();
        int i = 0, j = 0;
        while (i < n && j < m) {
            if (Objects.equals(a[i], b[j])) {
                lines.add(new LineDiff("same", a[i], b[j]));
                i++;
                j++;
            } else if (dp[i + 1][j] >= dp[i][j + 1]) {
                lines.add(new LineDiff("removed", a[i], null));
                i++;
            } else {
                lines.add(new LineDiff("added", null, b[j]));
                j++;
            }
        }
        while (i < n) {
            lines.add(new LineDiff("removed", a[i++], null));
        }
        while (j < m) {
            lines.add(new LineDiff("added", null, b[j++]));
        }
        return lines;
    }

    private ResumeProfile.WorkExperience findWork(Map<String, ResumeProfile.WorkExperience> map,
                                                  ResumeProfile.WorkExperience target) {
        String label = labelWork(target);
        for (ResumeProfile.WorkExperience w : map.values()) {
            if (labelWork(w).equals(label)) return w;
        }
        return null;
    }

    private ResumeProfile.ProjectExperience findProject(Map<String, ResumeProfile.ProjectExperience> map,
                                                        ResumeProfile.ProjectExperience target) {
        String label = labelProject(target);
        for (ResumeProfile.ProjectExperience p : map.values()) {
            if (labelProject(p).equals(label)) return p;
        }
        return null;
    }

    private String workKey(ResumeProfile.WorkExperience w, int i) {
        return labelWork(w) + "#" + i;
    }

    private String projectKey(ResumeProfile.ProjectExperience p, int i) {
        return labelProject(p) + "#" + i;
    }

    private String labelWork(ResumeProfile.WorkExperience w) {
        return blankToEmpty(w.getCompany()) + " · " + blankToEmpty(w.getTitle());
    }

    private String labelProject(ResumeProfile.ProjectExperience p) {
        return blankToEmpty(p.getName());
    }

    private String summarizeWork(ResumeProfile.WorkExperience w) {
        StringBuilder sb = new StringBuilder();
        sb.append(labelWork(w));
        if (w.getHighlights() != null) {
            for (String h : w.getHighlights()) sb.append("\n- ").append(h);
        }
        return sb.toString();
    }

    private String summarizeProject(ResumeProfile.ProjectExperience p) {
        StringBuilder sb = new StringBuilder();
        sb.append(labelProject(p));
        if (notBlank(p.getRole())) sb.append("｜").append(p.getRole());
        if (notBlank(p.getPeriod())) sb.append(" ").append(p.getPeriod());
        if (notBlank(p.getDescription())) sb.append("\n").append(p.getDescription());
        if (p.getAchievements() != null) {
            for (String a : p.getAchievements()) sb.append("\n- ").append(a);
        }
        return sb.toString();
    }

    private String blob(ResumeProfile r) {
        return resumeExportService.toMarkdown(r);
    }

    private String blankToEmpty(String s) {
        return s == null ? "" : s.trim();
    }

    private boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    public static class DiffResult {
        public int changedCount;
        public List<Change> changes = new ArrayList<>();
        public List<String> warnings = new ArrayList<>();
        public String originalMarkdown;
        public String currentMarkdown;
        public List<LineDiff> lineDiff = new ArrayList<>();

        public int getChangedCount() { return changedCount; }
        public List<Change> getChanges() { return changes; }
        public List<String> getWarnings() { return warnings; }
        public String getOriginalMarkdown() { return originalMarkdown; }
        public String getCurrentMarkdown() { return currentMarkdown; }
        public List<LineDiff> getLineDiff() { return lineDiff; }
    }

    public static class Change {
        public String path;
        public String status;
        public String before;
        public String after;

        static Change unchanged(String path, String before, String after) {
            return of(path, "unchanged", before, after);
        }

        static Change added(String path, String after) {
            return of(path, "added", null, after);
        }

        static Change removed(String path, String before) {
            return of(path, "removed", before, null);
        }

        static Change changed(String path, String before, String after) {
            return of(path, "changed", before, after);
        }

        private static Change of(String path, String status, String before, String after) {
            Change c = new Change();
            c.path = path;
            c.status = status;
            c.before = before;
            c.after = after;
            return c;
        }

        public String getPath() { return path; }
        public String getStatus() { return status; }
        public String getBefore() { return before; }
        public String getAfter() { return after; }
    }

    public static class LineDiff {
        public String type;
        public String left;
        public String right;

        public LineDiff(String type, String left, String right) {
            this.type = type;
            this.left = left;
            this.right = right;
        }

        public String getType() { return type; }
        public String getLeft() { return left; }
        public String getRight() { return right; }
    }
}

package com.jianli.resumeagent.agent;

import com.jianli.resumeagent.config.LlmSettings;
import com.jianli.resumeagent.domain.AgentPhase;
import com.jianli.resumeagent.domain.GapItem;
import com.jianli.resumeagent.domain.MatchStatus;
import com.jianli.resumeagent.domain.SessionState;
import com.jianli.resumeagent.service.LlmStructureService;
import com.jianli.resumeagent.service.PdfGenerateService;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * 无有效 LLM Key 时的本地降级对话，保证演示链路可继续。
 */
@Service
public class OfflineChatService {

    private final LlmSettings llmSettings;
    private final LlmStructureService llmStructureService;
    private final PdfGenerateService pdfGenerateService;

    public OfflineChatService(LlmSettings llmSettings,
                              LlmStructureService llmStructureService,
                              PdfGenerateService pdfGenerateService) {
        this.llmSettings = llmSettings;
        this.llmStructureService = llmStructureService;
        this.pdfGenerateService = pdfGenerateService;
    }

    public String reply(SessionState state, String userMessage) {
        String msg = userMessage == null ? "" : userMessage.trim();
        String lower = msg.toLowerCase(Locale.ROOT);

        if (containsAny(lower, "生成pdf", "导出pdf", "生成简历", "出 pdf", "出pdf", "下载pdf")) {
            return generatePdf(state);
        }
        if (containsAny(lower, "分析缺口", "缺口", "匹配一下", "再分析")) {
            return analyzeGaps(state);
        }
        if (msg.length() > 40 && looksLikeEnrichment(msg)) {
            state.setProfile(llmStructureService.mergeEnrichment(state.getProfile(), msg));
            state.setPhase(AgentPhase.ENRICH);
            analyzeGaps(state);
            return """
                    【阶段: ENRICH】（本地降级模式）
                    已把你补充的经历合并进履历画像，并刷新缺口。
                    右侧可查看最新缺口；确认后可说「生成 PDF」。
                    
                    """ + llmSettings.configHint();
        }

        // extract simple fields
        if (msg.contains("目标") || msg.contains("想投") || msg.contains("投递")) {
            String title = extractAfter(msg, "目标岗位", "目标", "想投", "投递");
            if (title != null) {
                state.getProfile().setTargetTitle(title);
            }
        }
        if (msg.contains("目前") || msg.contains("当前") || msg.contains("我是")) {
            String title = extractAfter(msg, "当前职位", "目前是", "我是", "职位");
            if (title != null) {
                state.getProfile().setCurrentTitle(title);
            }
        }

        StringBuilder sb = new StringBuilder();
        sb.append("【阶段: ").append(state.getPhase()).append("】（本地降级模式：未配置有效 LLM）\n\n");
        sb.append("我仍可协助你走完：上传简历 / 粘贴 JD / 缺口查看 / 生成 PDF。\n");
        sb.append("- 已上传简历：").append(state.getUploadedFileName() == null ? "否" : state.getUploadedFileName()).append('\n');
        sb.append("- 当前职位：").append(nullTo(state.getProfile().getCurrentTitle())).append('\n');
        sb.append("- 目标岗位：").append(nullTo(state.getProfile().getTargetTitle())).append('\n');
        sb.append("- 目标 JD：").append(state.getTargetJd() == null ? "未设置（请在中间栏粘贴 JD）" : "已设置").append('\n');
        if (state.getGapReport() != null) {
            sb.append("- 缺口：匹配 ").append(state.getGapReport().getMatchedCount())
                    .append(" / 部分 ").append(state.getGapReport().getPartialCount())
                    .append(" / 缺失 ").append(state.getGapReport().getMissingCount()).append('\n');
            List<GapItem> missing = state.getGapReport().getItems().stream()
                    .filter(i -> i.getStatus() == MatchStatus.MISSING || i.getStatus() == MatchStatus.PARTIAL)
                    .limit(2)
                    .collect(Collectors.toList());
            if (!missing.isEmpty()) {
                sb.append("\n建议先补充：\n");
                for (GapItem item : missing) {
                    sb.append("• ").append(item.getFollowUpQuestion() != null ? item.getFollowUpQuestion() : item.getRequirement()).append('\n');
                }
            }
        } else {
            sb.append("\n下一步：在中间栏粘贴 JD，点击「解析 JD + 搜大厂要求」。\n");
        }
        sb.append("\n").append(llmSettings.configHint());
        return sb.toString();
    }

    private String generatePdf(SessionState state) {
        try {
            var source = state.getDraft() != null ? state.getDraft() : state.getProfile();
            Path pdf = pdfGenerateService.generate(state.getSessionId(), source,
                    state.getResumeTemplate(), state.getExportSectionOrder());
            state.setPdfPath(pdf.toAbsolutePath().toString());
            state.setPdfReady(true);
            state.setPhase(AgentPhase.EXPORT);
            String url = "/api/sessions/" + state.getSessionId() + "/export?format=pdf&template=" + state.getResumeTemplate();
            state.addMessage("assistant", "已生成 PDF",
                    new SessionState.FileAttachment("export",
                            (source.getFullName() != null ? source.getFullName() : "resume") + ".pdf",
                            url, "pdf"));
            return "PDF 已生成，可在对话中点击文件下载。\n\n注意：当前为本地降级模式，未做 LLM 定制改写。";
        } catch (Exception ex) {
            return "生成 PDF 失败：" + ex.getMessage() + "。请先上传简历或补充履历信息。";
        }
    }

    private String analyzeGaps(SessionState state) {
        if (state.getTargetJd() == null) {
            return "还没有目标 JD。请先在中间栏粘贴 JD 并点击解析。";
        }
        state.setGapReport(llmStructureService.analyzeGaps(
                state.getProfile(), state.getTargetJd(), state.getBenchmarkJds()));
        state.setPhase(AgentPhase.GAP);
        return "【阶段: GAP】缺口已刷新：缺失 "
                + state.getGapReport().getMissingCount()
                + " 项。请在右侧查看，并在对话里补充真实经历。";
    }

    private boolean looksLikeEnrichment(String msg) {
        return msg.contains("项目") || msg.contains("负责") || msg.contains("优化")
                || msg.contains("提升") || msg.contains("QPS") || msg.contains("业绩")
                || msg.contains("带领") || msg.contains("%");
    }

    private boolean containsAny(String text, String... keys) {
        for (String k : keys) {
            if (text.contains(k.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private String extractAfter(String msg, String... keys) {
        for (String key : keys) {
            int idx = msg.indexOf(key);
            if (idx >= 0) {
                String rest = msg.substring(idx + key.length()).replaceFirst("^[:：\\s]+", "");
                rest = rest.split("[，。；;\n]")[0].trim();
                if (!rest.isEmpty() && rest.length() <= 40) {
                    return rest;
                }
            }
        }
        return null;
    }

    private String nullTo(String v) {
        return v == null || v.isBlank() ? "未填写" : v;
    }
}

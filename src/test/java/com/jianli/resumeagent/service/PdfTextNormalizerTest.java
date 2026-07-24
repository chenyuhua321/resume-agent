package com.jianli.resumeagent.service;

import com.jianli.resumeagent.domain.ResumeProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PdfTextNormalizerTest {

    @Test
    void joinsPdfSoftLineBreaks() {
        String raw = """
                核心项目经历
                海雀智选智能招聘平台 2024.10 - 2025.12｜核心后端开发
                
                智能职位分配：基于人才密度构建综合评分模型，推动职位
                发布由人工经验转向数据驱动。
                
                自然语言智能查询与性能优化：建设管家助手智能查询能力，编排为
                固定业务流程，支持 10+ 类业务指令。
                """;
        String out = PdfTextNormalizer.normalize(raw);
        assertTrue(out.contains("推动职位发布由人工经验转向数据驱动。"));
        assertTrue(out.contains("编排为固定业务流程"));
        assertFalse(out.contains("推动职位\n发布"));
    }

    @Test
    void heuristicKeepsProjectParagraphs() {
        String raw = PdfTextNormalizer.normalize("""
                核心项目经历
                海雀智选智能招聘平台 2024.10 - 2025.12｜核心后端开发
                
                智能职位分配：基于人才密度构建综合评分模型，推动职位
                发布由人工经验转向数据驱动。
                
                BossHi 协同办公平台 2021.11 - 2025.06｜核心后端开发
                核心模块建设：负责日程、工作流等模块设计与开发。
                """);
        ResumeProfile profile = new HeuristicResumeParser().parse(raw);
        assertEquals(2, profile.getProjects().size());
        assertTrue(profile.getProjects().get(0).getDescription().contains("推动职位发布"));
        assertFalse(profile.getProjects().stream().anyMatch(p ->
                p.getName() != null && p.getName().startsWith("发布")));
    }
}

package com.jianli.resumeagent.service;

import com.jianli.resumeagent.domain.ResumeProfile;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
public class ResumeProfileCopy {

    public ResumeProfile deepCopy(ResumeProfile src) {
        if (src == null) {
            return new ResumeProfile();
        }
        ResumeProfile r = new ResumeProfile();
        r.setFullName(src.getFullName());
        r.setPhone(src.getPhone());
        r.setEmail(src.getEmail());
        r.setCity(src.getCity());
        r.setCurrentTitle(src.getCurrentTitle());
        r.setTargetTitle(src.getTargetTitle());
        r.setYearsOfExperience(src.getYearsOfExperience());
        r.setSummary(src.getSummary());
        r.setFromLlm(src.getFromLlm());
        r.setDegraded(src.getDegraded());
        r.setParseQualityScore(src.getParseQualityScore());
        r.setParseNote(src.getParseNote());
        r.setEducation(copyEducation(src.getEducation()));
        r.setWorkExperiences(copyWorks(src.getWorkExperiences()));
        r.setProjects(copyProjects(src.getProjects()));
        r.setSkills(src.getSkills() == null ? new ArrayList<>() : new ArrayList<>(src.getSkills()));
        r.setCertificates(src.getCertificates() == null ? new ArrayList<>() : new ArrayList<>(src.getCertificates()));
        return r;
    }

    private List<ResumeProfile.Education> copyEducation(List<ResumeProfile.Education> list) {
        List<ResumeProfile.Education> out = new ArrayList<>();
        if (list == null) return out;
        for (ResumeProfile.Education e : list) {
            ResumeProfile.Education n = new ResumeProfile.Education();
            n.setSchool(e.getSchool());
            n.setDegree(e.getDegree());
            n.setMajor(e.getMajor());
            n.setStartDate(e.getStartDate());
            n.setEndDate(e.getEndDate());
            out.add(n);
        }
        return out;
    }

    private List<ResumeProfile.WorkExperience> copyWorks(List<ResumeProfile.WorkExperience> list) {
        List<ResumeProfile.WorkExperience> out = new ArrayList<>();
        if (list == null) return out;
        for (ResumeProfile.WorkExperience w : list) {
            ResumeProfile.WorkExperience n = new ResumeProfile.WorkExperience();
            n.setCompany(w.getCompany());
            n.setTitle(w.getTitle());
            n.setStartDate(w.getStartDate());
            n.setEndDate(w.getEndDate());
            n.setHighlights(w.getHighlights() == null ? new ArrayList<>() : new ArrayList<>(w.getHighlights()));
            out.add(n);
        }
        return out;
    }

    private List<ResumeProfile.ProjectExperience> copyProjects(List<ResumeProfile.ProjectExperience> list) {
        List<ResumeProfile.ProjectExperience> out = new ArrayList<>();
        if (list == null) return out;
        for (ResumeProfile.ProjectExperience p : list) {
            ResumeProfile.ProjectExperience n = new ResumeProfile.ProjectExperience();
            n.setName(p.getName());
            n.setRole(p.getRole());
            n.setPeriod(p.getPeriod());
            n.setDescription(p.getDescription());
            n.setAchievements(p.getAchievements() == null ? new ArrayList<>() : new ArrayList<>(p.getAchievements()));
            n.setTechStack(p.getTechStack() == null ? new ArrayList<>() : new ArrayList<>(p.getTechStack()));
            out.add(n);
        }
        return out;
    }
}

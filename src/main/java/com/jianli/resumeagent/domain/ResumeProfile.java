package com.jianli.resumeagent.domain;

import java.util.ArrayList;
import java.util.List;

public class ResumeProfile {

    private String fullName;
    private String phone;
    private String email;
    private String city;
    private String currentTitle;
    private String targetTitle;
    private Integer yearsOfExperience;
    private String summary;
    private List<Education> education = new ArrayList<>();
    private List<WorkExperience> workExperiences = new ArrayList<>();
    private List<ProjectExperience> projects = new ArrayList<>();
    private List<String> skills = new ArrayList<>();
    private List<String> certificates = new ArrayList<>();
    /** 解析质量元信息：是否降级、分数、说明 */
    private Boolean fromLlm;
    private Boolean degraded;
    private Integer parseQualityScore;
    private String parseNote;

    public String getFullName() {
        return fullName;
    }

    public void setFullName(String fullName) {
        this.fullName = fullName;
    }

    public String getPhone() {
        return phone;
    }

    public void setPhone(String phone) {
        this.phone = phone;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getCity() {
        return city;
    }

    public void setCity(String city) {
        this.city = city;
    }

    public String getCurrentTitle() {
        return currentTitle;
    }

    public void setCurrentTitle(String currentTitle) {
        this.currentTitle = currentTitle;
    }

    public String getTargetTitle() {
        return targetTitle;
    }

    public void setTargetTitle(String targetTitle) {
        this.targetTitle = targetTitle;
    }

    public Integer getYearsOfExperience() {
        return yearsOfExperience;
    }

    public void setYearsOfExperience(Integer yearsOfExperience) {
        this.yearsOfExperience = yearsOfExperience;
    }

    public String getSummary() {
        return summary;
    }

    public void setSummary(String summary) {
        this.summary = summary;
    }

    public List<Education> getEducation() {
        return education;
    }

    public void setEducation(List<Education> education) {
        this.education = education != null ? education : new ArrayList<>();
    }

    public List<WorkExperience> getWorkExperiences() {
        return workExperiences;
    }

    public void setWorkExperiences(List<WorkExperience> workExperiences) {
        this.workExperiences = workExperiences != null ? workExperiences : new ArrayList<>();
    }

    public List<ProjectExperience> getProjects() {
        return projects;
    }

    public void setProjects(List<ProjectExperience> projects) {
        this.projects = projects != null ? projects : new ArrayList<>();
    }

    public List<String> getSkills() {
        return skills;
    }

    public void setSkills(List<String> skills) {
        this.skills = skills != null ? skills : new ArrayList<>();
    }

    public List<String> getCertificates() {
        return certificates;
    }

    public void setCertificates(List<String> certificates) {
        this.certificates = certificates != null ? certificates : new ArrayList<>();
    }

    public Boolean getFromLlm() {
        return fromLlm;
    }

    public void setFromLlm(Boolean fromLlm) {
        this.fromLlm = fromLlm;
    }

    public Boolean getDegraded() {
        return degraded;
    }

    public void setDegraded(Boolean degraded) {
        this.degraded = degraded;
    }

    public Integer getParseQualityScore() {
        return parseQualityScore;
    }

    public void setParseQualityScore(Integer parseQualityScore) {
        this.parseQualityScore = parseQualityScore;
    }

    public String getParseNote() {
        return parseNote;
    }

    public void setParseNote(String parseNote) {
        this.parseNote = parseNote;
    }

    public static class Education {
        private String school;
        private String degree;
        private String major;
        private String startDate;
        private String endDate;

        public String getSchool() {
            return school;
        }

        public void setSchool(String school) {
            this.school = school;
        }

        public String getDegree() {
            return degree;
        }

        public void setDegree(String degree) {
            this.degree = degree;
        }

        public String getMajor() {
            return major;
        }

        public void setMajor(String major) {
            this.major = major;
        }

        public String getStartDate() {
            return startDate;
        }

        public void setStartDate(String startDate) {
            this.startDate = startDate;
        }

        public String getEndDate() {
            return endDate;
        }

        public void setEndDate(String endDate) {
            this.endDate = endDate;
        }
    }

    public static class WorkExperience {
        private String company;
        private String title;
        private String startDate;
        private String endDate;
        private List<String> highlights = new ArrayList<>();

        public String getCompany() {
            return company;
        }

        public void setCompany(String company) {
            this.company = company;
        }

        public String getTitle() {
            return title;
        }

        public void setTitle(String title) {
            this.title = title;
        }

        public String getStartDate() {
            return startDate;
        }

        public void setStartDate(String startDate) {
            this.startDate = startDate;
        }

        public String getEndDate() {
            return endDate;
        }

        public void setEndDate(String endDate) {
            this.endDate = endDate;
        }

        public List<String> getHighlights() {
            return highlights;
        }

        public void setHighlights(List<String> highlights) {
            this.highlights = highlights != null ? highlights : new ArrayList<>();
        }
    }

    public static class ProjectExperience {
        private String name;
        private String role;
        private String period;
        private String description;
        private List<String> achievements = new ArrayList<>();
        private List<String> techStack = new ArrayList<>();

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getRole() {
            return role;
        }

        public void setRole(String role) {
            this.role = role;
        }

        public String getPeriod() {
            return period;
        }

        public void setPeriod(String period) {
            this.period = period;
        }

        public String getDescription() {
            return description;
        }

        public void setDescription(String description) {
            this.description = description;
        }

        public List<String> getAchievements() {
            return achievements;
        }

        public void setAchievements(List<String> achievements) {
            this.achievements = achievements != null ? achievements : new ArrayList<>();
        }

        public List<String> getTechStack() {
            return techStack;
        }

        public void setTechStack(List<String> techStack) {
            this.techStack = techStack != null ? techStack : new ArrayList<>();
        }
    }
}

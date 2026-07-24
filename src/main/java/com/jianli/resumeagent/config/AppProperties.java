package com.jianli.resumeagent.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app")
public class AppProperties {

    private final Storage storage = new Storage();
    private final Search search = new Search();
    private final Agent agent = new Agent();

    public Storage getStorage() {
        return storage;
    }

    public Search getSearch() {
        return search;
    }

    public Agent getAgent() {
        return agent;
    }

    public static class Storage {
        private String uploadDir = "./data/uploads";
        private String pdfDir = "./data/pdfs";

        public String getUploadDir() {
            return uploadDir;
        }

        public void setUploadDir(String uploadDir) {
            this.uploadDir = uploadDir;
        }

        public String getPdfDir() {
            return pdfDir;
        }

        public void setPdfDir(String pdfDir) {
            this.pdfDir = pdfDir;
        }
    }

    public static class Search {
        private String tavilyApiKey = "";
        private String tavilyBaseUrl = "https://api.tavily.com";
        private int maxResults = 6;

        public String getTavilyApiKey() {
            return tavilyApiKey;
        }

        public void setTavilyApiKey(String tavilyApiKey) {
            this.tavilyApiKey = tavilyApiKey;
        }

        public String getTavilyBaseUrl() {
            return tavilyBaseUrl;
        }

        public void setTavilyBaseUrl(String tavilyBaseUrl) {
            this.tavilyBaseUrl = tavilyBaseUrl;
        }

        public int getMaxResults() {
            return maxResults;
        }

        public void setMaxResults(int maxResults) {
            this.maxResults = maxResults;
        }

        public boolean isConfigured() {
            return tavilyApiKey != null && !tavilyApiKey.isBlank();
        }
    }

    public static class Agent {
        private int maxHistory = 40;
        /** 单次用户消息内，模型可执行工具的最大轮次（每轮 = 一次 tool_calls 执行后再回模型） */
        private int maxToolRounds = 8;
        private String resumePageSize = "A4";

        public int getMaxHistory() {
            return maxHistory;
        }

        public void setMaxHistory(int maxHistory) {
            this.maxHistory = maxHistory;
        }

        public int getMaxToolRounds() {
            return maxToolRounds;
        }

        public void setMaxToolRounds(int maxToolRounds) {
            this.maxToolRounds = maxToolRounds <= 0 ? 8 : maxToolRounds;
        }

        public String getResumePageSize() {
            return resumePageSize;
        }

        public void setResumePageSize(String resumePageSize) {
            this.resumePageSize = resumePageSize;
        }
    }
}

package com.copilot.vlance.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

@ConfigurationProperties(prefix = "copilot")
public class CopilotProperties {

    private boolean schedulerEnabled = true;
    private long scanIntervalMs = 1_200_000L; // 20 minutes
    private long scanJitterMinMs = 1_000L;
    private long scanJitterMaxMs = 5_000L;
    private Collector collector = new Collector();
    private Llm llm = new Llm();
    private Telegram telegram = new Telegram();
    private Admin admin = new Admin();
    private Workspace workspace = new Workspace();
    private Billing billing = new Billing();

    public Billing getBilling() {
        return billing;
    }

    public void setBilling(Billing billing) {
        this.billing = billing;
    }

    public Workspace getWorkspace() {
        return workspace;
    }

    public void setWorkspace(Workspace workspace) {
        this.workspace = workspace;
    }

    public Admin getAdmin() {
        return admin;
    }

    public void setAdmin(Admin admin) {
        this.admin = admin;
    }

    public boolean isSchedulerEnabled() {
        return schedulerEnabled;
    }

    public void setSchedulerEnabled(boolean schedulerEnabled) {
        this.schedulerEnabled = schedulerEnabled;
    }

    public long getScanIntervalMs() {
        return scanIntervalMs;
    }

    public void setScanIntervalMs(long scanIntervalMs) {
        this.scanIntervalMs = scanIntervalMs;
    }

    public long getScanJitterMinMs() {
        return scanJitterMinMs;
    }

    public void setScanJitterMinMs(long scanJitterMinMs) {
        this.scanJitterMinMs = scanJitterMinMs;
    }

    public long getScanJitterMaxMs() {
        return scanJitterMaxMs;
    }

    public void setScanJitterMaxMs(long scanJitterMaxMs) {
        this.scanJitterMaxMs = scanJitterMaxMs;
    }

    public Collector getCollector() {
        return collector;
    }

    public void setCollector(Collector collector) {
        this.collector = collector;
    }

    public Llm getLlm() {
        return llm;
    }

    public void setLlm(Llm llm) {
        this.llm = llm;
    }

    public Telegram getTelegram() {
        return telegram;
    }

    public void setTelegram(Telegram telegram) {
        this.telegram = telegram;
    }

    public static class Collector {
        private int timeoutMs = 15_000;
        private int maxJobsPerScan = 20;
        private boolean fetchDetailPages = true;
        private boolean playwrightFallbackEnabled = true;
        private boolean dryRun = false;

        public boolean isDryRun() {
            return dryRun;
        }

        public void setDryRun(boolean dryRun) {
            this.dryRun = dryRun;
        }
        private String userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
        private PlatformConfig vlance = defaultVlanceConfig();
        private PlatformConfig freelancer = defaultFreelancerConfig();

        private static PlatformConfig defaultVlanceConfig() {
            PlatformConfig cfg = new PlatformConfig();
            cfg.setEnabled(true);
            cfg.setBaseUrl("https://www.vlance.vn");
            cfg.setListUrls(new ArrayList<>(List.of("https://www.vlance.vn/viec-lam-freelance")));
            cfg.setRequestDelayMs(1_800L);
            cfg.setRateLimitPerMinute(20);
            return cfg;
        }

        private static PlatformConfig defaultFreelancerConfig() {
            PlatformConfig cfg = new PlatformConfig();
            cfg.setEnabled(true);
            cfg.setBaseUrl("https://www.vn.freelancer.com");
            cfg.setListUrls(new ArrayList<>(List.of(
                    "https://www.vn.freelancer.com/jobs/java/",
                    "https://www.vn.freelancer.com/jobs/spring-boot/"
            )));
            cfg.setRequestDelayMs(2_500L);
            cfg.setRateLimitPerMinute(15);
            return cfg;
        }

        public int getTimeoutMs() {
            return timeoutMs;
        }

        public void setTimeoutMs(int timeoutMs) {
            this.timeoutMs = timeoutMs;
        }

        public int getMaxJobsPerScan() {
            return maxJobsPerScan;
        }

        public void setMaxJobsPerScan(int maxJobsPerScan) {
            this.maxJobsPerScan = maxJobsPerScan;
        }

        public boolean isFetchDetailPages() {
            return fetchDetailPages;
        }

        public void setFetchDetailPages(boolean fetchDetailPages) {
            this.fetchDetailPages = fetchDetailPages;
        }

        public boolean isPlaywrightFallbackEnabled() {
            return playwrightFallbackEnabled;
        }

        public void setPlaywrightFallbackEnabled(boolean playwrightFallbackEnabled) {
            this.playwrightFallbackEnabled = playwrightFallbackEnabled;
        }

        public String getUserAgent() {
            return userAgent;
        }

        public void setUserAgent(String userAgent) {
            this.userAgent = userAgent;
        }

        public PlatformConfig getVlance() {
            return vlance;
        }

        public void setVlance(PlatformConfig vlance) {
            this.vlance = vlance;
        }

        public PlatformConfig getFreelancer() {
            return freelancer;
        }

        public void setFreelancer(PlatformConfig freelancer) {
            this.freelancer = freelancer;
        }
    }

    public static class PlatformConfig {
        private boolean enabled = true;
        private String baseUrl;
        private List<String> listUrls = new ArrayList<>();
        private long minDelayMs = 1_500L;
        private long maxDelayMs = 5_000L;
        private int maxPages = 2;
        private long requestDelayMs = 2_000L;
        private int rateLimitPerMinute = 20;
        private String cardSelector = "";
        private String titleSelector = "";
        private String descriptionSelector = "";
        private String budgetSelector = "";
        private String skillSelector = "";

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public List<String> getListUrls() {
            return listUrls;
        }

        public void setListUrls(List<String> listUrls) {
            this.listUrls = listUrls;
        }

        public long getMinDelayMs() {
            return minDelayMs;
        }

        public void setMinDelayMs(long minDelayMs) {
            this.minDelayMs = minDelayMs;
        }

        public long getMaxDelayMs() {
            return maxDelayMs;
        }

        public void setMaxDelayMs(long maxDelayMs) {
            this.maxDelayMs = maxDelayMs;
        }

        public int getMaxPages() {
            return maxPages;
        }

        public void setMaxPages(int maxPages) {
            this.maxPages = maxPages;
        }

        public long getRequestDelayMs() {
            return requestDelayMs;
        }

        public void setRequestDelayMs(long requestDelayMs) {
            this.requestDelayMs = requestDelayMs;
        }

        public int getRateLimitPerMinute() {
            return rateLimitPerMinute;
        }

        public void setRateLimitPerMinute(int rateLimitPerMinute) {
            this.rateLimitPerMinute = rateLimitPerMinute;
        }

        public String getCardSelector() {
            return cardSelector;
        }

        public void setCardSelector(String cardSelector) {
            this.cardSelector = cardSelector;
        }

        public String getTitleSelector() {
            return titleSelector;
        }

        public void setTitleSelector(String titleSelector) {
            this.titleSelector = titleSelector;
        }

        public String getDescriptionSelector() {
            return descriptionSelector;
        }

        public void setDescriptionSelector(String descriptionSelector) {
            this.descriptionSelector = descriptionSelector;
        }

        public String getBudgetSelector() {
            return budgetSelector;
        }

        public void setBudgetSelector(String budgetSelector) {
            this.budgetSelector = budgetSelector;
        }

        public String getSkillSelector() {
            return skillSelector;
        }

        public void setSkillSelector(String skillSelector) {
            this.skillSelector = skillSelector;
        }
    }

    public static class Llm {
        private String provider = "mock";
        private String apiKey = "";
        private String model = "gemini-2.5-flash";
        private String fastModel = "gemini-2.5-flash";
        private String smartModel = "gemini-2.5-pro";
        private String baseUrl = "";
        private int timeoutMs = 45_000;
        private double temperature = 0.3;
        private double dailyBudgetUsd = 1.00;
        private int maxCallsPerDay = 200;

        public String getProvider() {
            return provider;
        }

        public void setProvider(String provider) {
            this.provider = provider;
        }

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public String getFastModel() {
            return (fastModel == null || fastModel.isBlank()) ? model : fastModel;
        }

        public void setFastModel(String fastModel) {
            this.fastModel = fastModel;
        }

        public String getSmartModel() {
            return (smartModel == null || smartModel.isBlank()) ? model : smartModel;
        }

        public void setSmartModel(String smartModel) {
            this.smartModel = smartModel;
        }

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public int getTimeoutMs() {
            return timeoutMs;
        }

        public void setTimeoutMs(int timeoutMs) {
            this.timeoutMs = timeoutMs;
        }

        public double getTemperature() {
            return temperature;
        }

        public void setTemperature(double temperature) {
            this.temperature = temperature;
        }

        public double getDailyBudgetUsd() {
            return dailyBudgetUsd;
        }

        public void setDailyBudgetUsd(double dailyBudgetUsd) {
            this.dailyBudgetUsd = dailyBudgetUsd;
        }

        public int getMaxCallsPerDay() {
            return maxCallsPerDay;
        }

        public void setMaxCallsPerDay(int maxCallsPerDay) {
            this.maxCallsPerDay = maxCallsPerDay;
        }
    }

    public static class Telegram {
        private boolean enabled = false;
        private String mode = "polling";
        private String botToken = "";
        private String hanaBotToken = "";
        private java.util.Map<String, String> agentTokens = new java.util.LinkedHashMap<>();
        private String chatId = "";
        private String groupChatId = "";
        private String webhookSecret = "";
        private long pollingIntervalMs = 3_000L;

        public java.util.Map<String, String> getAgentTokens() {
            return agentTokens;
        }

        public void setAgentTokens(java.util.Map<String, String> agentTokens) {
            this.agentTokens = agentTokens;
        }

        public String getHanaBotToken() {
            return hanaBotToken;
        }

        public void setHanaBotToken(String hanaBotToken) {
            this.hanaBotToken = hanaBotToken;
        }

        public String getGroupChatId() {
            return groupChatId;
        }

        public void setGroupChatId(String groupChatId) {
            this.groupChatId = groupChatId;
        }

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getMode() {
            return mode;
        }

        public void setMode(String mode) {
            this.mode = mode;
        }

        public String getBotToken() {
            return botToken;
        }

        public void setBotToken(String botToken) {
            this.botToken = botToken;
        }

        public String getChatId() {
            return chatId;
        }

        public void setChatId(String chatId) {
            this.chatId = chatId;
        }

        public String getWebhookSecret() {
            return webhookSecret;
        }

        public void setWebhookSecret(String webhookSecret) {
            this.webhookSecret = webhookSecret;
        }

        public long getPollingIntervalMs() {
            return pollingIntervalMs;
        }

        public void setPollingIntervalMs(long pollingIntervalMs) {
            this.pollingIntervalMs = pollingIntervalMs;
        }
    }

    public static class Admin {
        private boolean authEnabled = true;
        private String username = "admin";
        private String password = "changeme";
        private String apiKey = "";
        private String apiKeyPrevious = "";

        public String getApiKeyPrevious() {
            return apiKeyPrevious;
        }

        public void setApiKeyPrevious(String apiKeyPrevious) {
            this.apiKeyPrevious = apiKeyPrevious;
        }

        public boolean isAuthEnabled() {
            return authEnabled;
        }

        public void setAuthEnabled(boolean authEnabled) {
            this.authEnabled = authEnabled;
        }

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(String password) {
            this.password = password;
        }

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }
    }

    public static class Workspace {
        private String rootDir = "./workspaces";

        public String getRootDir() {
            return rootDir;
        }

        public void setRootDir(String rootDir) {
            this.rootDir = rootDir;
        }
    }

    public static class Billing {
        private String webhookSecret = "dev-billing-webhook-secret";

        public String getWebhookSecret() {
            return webhookSecret;
        }

        public void setWebhookSecret(String webhookSecret) {
            this.webhookSecret = webhookSecret;
        }
    }
}

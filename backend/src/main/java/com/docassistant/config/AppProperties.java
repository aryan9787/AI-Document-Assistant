package com.docassistant.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

@ConfigurationProperties(prefix = "app")
public class AppProperties {

    private Security security = new Security();
    private Session session = new Session();
    private Upload upload = new Upload();
    private Chunking chunking = new Chunking();
    private Queue queue = new Queue();
    private Ratelimit ratelimit = new Ratelimit();
    private Ai ai = new Ai();
    private Eval eval = new Eval();

    public Security getSecurity() { return security; }
    public void setSecurity(Security security) { this.security = security; }

    public Session getSession() { return session; }
    public void setSession(Session session) { this.session = session; }

    public Upload getUpload() { return upload; }
    public void setUpload(Upload upload) { this.upload = upload; }

    public Chunking getChunking() { return chunking; }
    public void setChunking(Chunking chunking) { this.chunking = chunking; }

    public Queue getQueue() { return queue; }
    public void setQueue(Queue queue) { this.queue = queue; }

    public Ratelimit getRatelimit() { return ratelimit; }
    public void setRatelimit(Ratelimit ratelimit) { this.ratelimit = ratelimit; }

    public Ai getAi() { return ai; }
    public void setAi(Ai ai) { this.ai = ai; }

    public Eval getEval() { return eval; }
    public void setEval(Eval eval) { this.eval = eval; }

    public static class Security {
        private String frontendOrigin = "http://localhost:5173";
        private String ipHashSalt = "change-me-local-dev-salt-32-chars-min";
        private String trustedProxies = "";
        private boolean csrfEnabled = true;

        public String getFrontendOrigin() { return frontendOrigin; }
        public void setFrontendOrigin(String frontendOrigin) { this.frontendOrigin = frontendOrigin; }

        public String getIpHashSalt() { return ipHashSalt; }
        public void setIpHashSalt(String ipHashSalt) { this.ipHashSalt = ipHashSalt; }

        public String getTrustedProxies() { return trustedProxies; }
        public void setTrustedProxies(String trustedProxies) { this.trustedProxies = trustedProxies; }

        public List<String> getTrustedProxyList() {
            if (trustedProxies == null || trustedProxies.isBlank()) {
                return List.of();
            }
            return Arrays.stream(trustedProxies.split(","))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .toList();
        }

        public boolean isCsrfEnabled() { return csrfEnabled; }
        public void setCsrfEnabled(boolean csrfEnabled) { this.csrfEnabled = csrfEnabled; }
    }

    public static class Session {
        private String cookieName = "sid";
        private String csrfCookieName = "XSRF-TOKEN";
        private String csrfHeaderName = "X-XSRF-TOKEN";
        private boolean cookieSecure = false;
        private String cookieSameSite = "Lax";
        private int ttlHours = 24;
        private long cleanupIntervalMs = 900_000L;

        public String getCookieName() { return cookieName; }
        public void setCookieName(String cookieName) { this.cookieName = cookieName; }

        public String getCsrfCookieName() { return csrfCookieName; }
        public void setCsrfCookieName(String csrfCookieName) { this.csrfCookieName = csrfCookieName; }

        public String getCsrfHeaderName() { return csrfHeaderName; }
        public void setCsrfHeaderName(String csrfHeaderName) { this.csrfHeaderName = csrfHeaderName; }

        public boolean isCookieSecure() { return cookieSecure; }
        public void setCookieSecure(boolean cookieSecure) { this.cookieSecure = cookieSecure; }

        public String getCookieSameSite() { return cookieSameSite; }
        public void setCookieSameSite(String cookieSameSite) { this.cookieSameSite = cookieSameSite; }

        public int getTtlHours() { return ttlHours; }
        public void setTtlHours(int ttlHours) { this.ttlHours = ttlHours; }

        public long getCleanupIntervalMs() { return cleanupIntervalMs; }
        public void setCleanupIntervalMs(long cleanupIntervalMs) { this.cleanupIntervalMs = cleanupIntervalMs; }
    }

    public static class Upload {
        private long maxFileBytes = 10_485_760L;
        private int maxPages = 50;
        private int maxDocsPerSession = 3;
        private int minExtractedChars = 20;

        public long getMaxFileBytes() { return maxFileBytes; }
        public void setMaxFileBytes(long maxFileBytes) { this.maxFileBytes = maxFileBytes; }

        public int getMaxPages() { return maxPages; }
        public void setMaxPages(int maxPages) { this.maxPages = maxPages; }

        public int getMaxDocsPerSession() { return maxDocsPerSession; }
        public void setMaxDocsPerSession(int maxDocsPerSession) { this.maxDocsPerSession = maxDocsPerSession; }

        public int getMinExtractedChars() { return minExtractedChars; }
        public void setMinExtractedChars(int minExtractedChars) { this.minExtractedChars = minExtractedChars; }
    }

    public static class Chunking {
        private int chunkSizeChars = 900;
        private int chunkOverlapChars = 150;

        public int getChunkSizeChars() { return chunkSizeChars; }
        public void setChunkSizeChars(int chunkSizeChars) { this.chunkSizeChars = chunkSizeChars; }

        public int getChunkOverlapChars() { return chunkOverlapChars; }
        public void setChunkOverlapChars(int chunkOverlapChars) { this.chunkOverlapChars = chunkOverlapChars; }
    }

    public static class Queue {
        private boolean enabled = true;
        private int workerCount = 2;
        private long pollIntervalMs = 1000L;
        private int heartbeatIntervalSeconds = 15;
        private int heartbeatTimeoutSeconds = 60;
        private int leaseSeconds = 120;
        private long recoveryIntervalMs = 30_000L;
        private int maxAttempts = 3;
        private int retryBaseDelaySeconds = 5;
        private int retryMaxDelaySeconds = 120;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }

        public int getWorkerCount() { return workerCount; }
        public void setWorkerCount(int workerCount) { this.workerCount = workerCount; }

        public long getPollIntervalMs() { return pollIntervalMs; }
        public void setPollIntervalMs(long pollIntervalMs) { this.pollIntervalMs = pollIntervalMs; }

        public int getHeartbeatIntervalSeconds() { return heartbeatIntervalSeconds; }
        public void setHeartbeatIntervalSeconds(int heartbeatIntervalSeconds) { this.heartbeatIntervalSeconds = heartbeatIntervalSeconds; }

        public int getHeartbeatTimeoutSeconds() { return heartbeatTimeoutSeconds; }
        public void setHeartbeatTimeoutSeconds(int heartbeatTimeoutSeconds) { this.heartbeatTimeoutSeconds = heartbeatTimeoutSeconds; }

        public int getLeaseSeconds() { return leaseSeconds; }
        public void setLeaseSeconds(int leaseSeconds) { this.leaseSeconds = leaseSeconds; }

        public long getRecoveryIntervalMs() { return recoveryIntervalMs; }
        public void setRecoveryIntervalMs(long recoveryIntervalMs) { this.recoveryIntervalMs = recoveryIntervalMs; }

        public int getMaxAttempts() { return maxAttempts; }
        public void setMaxAttempts(int maxAttempts) { this.maxAttempts = maxAttempts; }

        public int getRetryBaseDelaySeconds() { return retryBaseDelaySeconds; }
        public void setRetryBaseDelaySeconds(int retryBaseDelaySeconds) { this.retryBaseDelaySeconds = retryBaseDelaySeconds; }

        public int getRetryMaxDelaySeconds() { return retryMaxDelaySeconds; }
        public void setRetryMaxDelaySeconds(int retryMaxDelaySeconds) { this.retryMaxDelaySeconds = retryMaxDelaySeconds; }
    }

    public static class Ratelimit {
        private int allApiPerIpPerMinute = 60;
        private int questionsPerIpPerMinute = 7;
        private int questionsPerIpPerDay = 30;
        private int uploadsPerIpPerDay = 10;
        private int questionsGlobalPerDay = 100;
        private int uploadsGlobalPerDay = 20;
        private int pagesGlobalPerDay = 300;

        public int getAllApiPerIpPerMinute() { return allApiPerIpPerMinute; }
        public void setAllApiPerIpPerMinute(int allApiPerIpPerMinute) { this.allApiPerIpPerMinute = allApiPerIpPerMinute; }

        public int getQuestionsPerIpPerMinute() { return questionsPerIpPerMinute; }
        public void setQuestionsPerIpPerMinute(int questionsPerIpPerMinute) { this.questionsPerIpPerMinute = questionsPerIpPerMinute; }

        public int getQuestionsPerIpPerDay() { return questionsPerIpPerDay; }
        public void setQuestionsPerIpPerDay(int questionsPerIpPerDay) { this.questionsPerIpPerDay = questionsPerIpPerDay; }

        public int getUploadsPerIpPerDay() { return uploadsPerIpPerDay; }
        public void setUploadsPerIpPerDay(int uploadsPerIpPerDay) { this.uploadsPerIpPerDay = uploadsPerIpPerDay; }

        public int getQuestionsGlobalPerDay() { return questionsGlobalPerDay; }
        public void setQuestionsGlobalPerDay(int questionsGlobalPerDay) { this.questionsGlobalPerDay = questionsGlobalPerDay; }

        public int getUploadsGlobalPerDay() { return uploadsGlobalPerDay; }
        public void setUploadsGlobalPerDay(int uploadsGlobalPerDay) { this.uploadsGlobalPerDay = uploadsGlobalPerDay; }

        public int getPagesGlobalPerDay() { return pagesGlobalPerDay; }
        public void setPagesGlobalPerDay(int pagesGlobalPerDay) { this.pagesGlobalPerDay = pagesGlobalPerDay; }
    }

    public static class Ai {
        private String provider = "mock";
        private boolean bedrockEnabled = false;
        private String awsRegion = "us-east-1";
        private String embeddingModelId = "amazon.titan-embed-text-v2:0";
        private int embeddingDimensions = 1024;
        private String answerModelId = "amazon.nova-micro-v1:0";
        private int maxInputContextTokens = 3000;
        private int maxOutputTokens = 512;
        private int topK = 5;
        private double minSimilarityThreshold = 0.25;
        private BigDecimal embeddingPricePer1mTokensUsd = new BigDecimal("0.02");
        private BigDecimal answerInputPricePer1mTokensUsd = new BigDecimal("0.035");
        private BigDecimal answerOutputPricePer1mTokensUsd = new BigDecimal("0.14");
        private int bedrockFallbackCooldownSeconds = 300;

        public String getProvider() { return provider; }
        public void setProvider(String provider) { this.provider = provider; }

        public boolean isBedrockEnabled() { return bedrockEnabled; }
        public void setBedrockEnabled(boolean bedrockEnabled) { this.bedrockEnabled = bedrockEnabled; }

        public String getAwsRegion() { return awsRegion; }
        public void setAwsRegion(String awsRegion) { this.awsRegion = awsRegion; }

        public String getEmbeddingModelId() { return embeddingModelId; }
        public void setEmbeddingModelId(String embeddingModelId) { this.embeddingModelId = embeddingModelId; }

        public int getEmbeddingDimensions() { return embeddingDimensions; }
        public void setEmbeddingDimensions(int embeddingDimensions) { this.embeddingDimensions = embeddingDimensions; }

        public String getAnswerModelId() { return answerModelId; }
        public void setAnswerModelId(String answerModelId) { this.answerModelId = answerModelId; }

        public int getMaxInputContextTokens() { return maxInputContextTokens; }
        public void setMaxInputContextTokens(int maxInputContextTokens) { this.maxInputContextTokens = maxInputContextTokens; }

        public int getMaxOutputTokens() { return maxOutputTokens; }
        public void setMaxOutputTokens(int maxOutputTokens) { this.maxOutputTokens = maxOutputTokens; }

        public int getTopK() { return topK; }
        public void setTopK(int topK) { this.topK = topK; }

        public double getMinSimilarityThreshold() { return minSimilarityThreshold; }
        public void setMinSimilarityThreshold(double minSimilarityThreshold) { this.minSimilarityThreshold = minSimilarityThreshold; }

        public BigDecimal getEmbeddingPricePer1mTokensUsd() { return embeddingPricePer1mTokensUsd; }
        public void setEmbeddingPricePer1mTokensUsd(BigDecimal embeddingPricePer1mTokensUsd) { this.embeddingPricePer1mTokensUsd = embeddingPricePer1mTokensUsd; }

        public BigDecimal getAnswerInputPricePer1mTokensUsd() { return answerInputPricePer1mTokensUsd; }
        public void setAnswerInputPricePer1mTokensUsd(BigDecimal answerInputPricePer1mTokensUsd) { this.answerInputPricePer1mTokensUsd = answerInputPricePer1mTokensUsd; }

        public BigDecimal getAnswerOutputPricePer1mTokensUsd() { return answerOutputPricePer1mTokensUsd; }
        public void setAnswerOutputPricePer1mTokensUsd(BigDecimal answerOutputPricePer1mTokensUsd) { this.answerOutputPricePer1mTokensUsd = answerOutputPricePer1mTokensUsd; }

        public int getBedrockFallbackCooldownSeconds() { return bedrockFallbackCooldownSeconds; }
        public void setBedrockFallbackCooldownSeconds(int bedrockFallbackCooldownSeconds) { this.bedrockFallbackCooldownSeconds = bedrockFallbackCooldownSeconds; }
    }

    public static class Eval {
        private boolean enabled = false;
        private String secret = "local-eval-secret";

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }

        public String getSecret() { return secret; }
        public void setSecret(String secret) { this.secret = secret; }
    }
}

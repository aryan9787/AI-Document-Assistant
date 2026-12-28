package com.docassistant.ai;

import com.docassistant.config.AppProperties;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic, zero-cost AI provider used for local development, CI, and automated tests.
 * Uses signed feature-hashing into normalized unit vectors so cosine similarity reflects real
 * lexical overlap without needing any AWS account.
 */
@Component
public class MockAiProvider implements AiProvider {

    private static final Set<String> STOPWORDS = Set.of(
            "the", "and", "for", "that", "this", "with", "from", "are", "was", "were", "have", "has",
            "had", "not", "but", "what", "when", "where", "which", "who", "why", "how", "does", "did",
            "can", "could", "should", "would", "about", "into", "your", "our", "their", "its", "will",
            "been", "being", "than", "then", "also", "more", "most", "some", "any", "all", "such",
            "there", "here", "only", "very", "just", "over", "under", "between", "after", "before",
            "during", "each", "other", "document", "documents", "file", "page", "say", "says", "tell"
    );

    private static final Pattern EXCERPT_PATTERN = Pattern.compile(
            "\\[(\\d+)]\\s*\\(([^)]+)\\):\\s*(.+?)(?=\\n\\[\\d+]|\\n</retrieved_document_excerpts>)",
            Pattern.DOTALL
    );

    private static final Pattern QUESTION_PATTERN = Pattern.compile(
            "<user_question>\\s*(.+?)\\s*</user_question>",
            Pattern.DOTALL
    );

    private final AppProperties properties;

    public MockAiProvider(AppProperties properties) {
        this.properties = properties;
    }

    @Override
    public String providerName() {
        return "MOCK";
    }

    @Override
    public String embeddingModelId() {
        return "mock-embed-v1";
    }

    @Override
    public String answerModelId() {
        return "mock-answer-v1";
    }

    @Override
    public EmbeddingResult embed(String text) {
        int dims = properties.getAi().getEmbeddingDimensions();
        float[] vector = new float[dims];
        List<String> tokens = tokenize(text);

        if (tokens.isEmpty()) {
            vector[0] = 1.0f;
            return new EmbeddingResult(vector, 1, embeddingModelId());
        }

        // Add unigrams (weight 1.0) and bigrams (weight 0.5) using signed hashing
        for (int i = 0; i < tokens.size(); i++) {
            addFeature(vector, tokens.get(i), 1.0f);
            if (i + 1 < tokens.size()) {
                addFeature(vector, tokens.get(i) + "_" + tokens.get(i + 1), 0.5f);
            }
        }

        normalize(vector);
        int estimatedTokens = Math.max(1, (int) Math.ceil(text.length() / 4.5));
        return new EmbeddingResult(vector, estimatedTokens, embeddingModelId());
    }

    @Override
    public AnswerResult generateAnswer(String systemPrompt, String userPrompt, int maxOutputTokens) {
        String question = extractQuestion(userPrompt);
        Set<String> queryTerms = new HashSet<>(tokenize(question));

        List<Excerpt> excerpts = extractExcerpts(userPrompt);
        if (excerpts.isEmpty()) {
            return new AnswerResult(
                    "I couldn't find this in your documents.",
                    estimateTokens(systemPrompt) + estimateTokens(userPrompt),
                    10,
                    answerModelId()
            );
        }

        // Pick the sentences from the retrieved excerpts with highest overlap against the user's question
        List<ScoredSentence> candidates = new ArrayList<>();
        for (Excerpt ex : excerpts) {
            String[] sentences = ex.content().split("(?<=[.!?])\\s+");
            for (String sentence : sentences) {
                String trimmed = sentence.trim();
                if (trimmed.length() < 12) {
                    continue;
                }
                List<String> terms = tokenize(trimmed);
                long overlap = terms.stream().filter(queryTerms::contains).distinct().count();
                candidates.add(new ScoredSentence(ex.index(), trimmed, overlap));
            }
        }

        candidates.sort(Comparator.comparingLong(ScoredSentence::overlap).reversed()
                .thenComparingInt(ScoredSentence::excerptIndex));

        StringBuilder answer = new StringBuilder();
        int maxSentences = Math.min(2, candidates.size());
        for (int i = 0; i < maxSentences; i++) {
            ScoredSentence sc = candidates.get(i);
            if (i > 0) {
                answer.append(" ");
            }
            answer.append(sc.sentence()).append(" [").append(sc.excerptIndex()).append("]");
        }

        if (answer.isEmpty()) {
            Excerpt top = excerpts.get(0);
            String snippet = top.content().length() > 240 ? top.content().substring(0, 240) + "..." : top.content();
            answer.append(snippet).append(" [").append(top.index()).append("]");
        }

        String finalAnswer = answer.toString().trim();
        int maxChars = Math.max(100, maxOutputTokens * 4);
        if (finalAnswer.length() > maxChars) {
            finalAnswer = finalAnswer.substring(0, maxChars).trim();
        }

        int inputTokens = estimateTokens(systemPrompt) + estimateTokens(userPrompt);
        int outputTokens = estimateTokens(finalAnswer);
        return new AnswerResult(finalAnswer, inputTokens, outputTokens, answerModelId());
    }

    private void addFeature(float[] vector, String feature, float weight) {
        byte[] hash = sha256(feature);
        int rawIndex = ((hash[0] & 0xFF) << 24)
                | ((hash[1] & 0xFF) << 16)
                | ((hash[2] & 0xFF) << 8)
                | (hash[3] & 0xFF);
        int bucket = Math.floorMod(rawIndex, vector.length);
        float sign = (hash[4] & 1) == 0 ? 1.0f : -1.0f;
        vector[bucket] += sign * weight;
    }

    private void normalize(float[] vector) {
        double sumSq = 0.0;
        for (float v : vector) {
            sumSq += (double) v * v;
        }
        if (sumSq == 0.0) {
            vector[0] = 1.0f;
            return;
        }
        float norm = (float) Math.sqrt(sumSq);
        for (int i = 0; i < vector.length; i++) {
            vector[i] /= norm;
        }
    }

    private List<String> tokenize(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        String normalized = text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
        if (normalized.isEmpty()) {
            return List.of();
        }
        return Arrays.stream(normalized.split("\\s+"))
                .map(this::lightStem)
                .filter(tok -> tok.length() >= 2 && !STOPWORDS.contains(tok))
                .toList();
    }

    private String lightStem(String token) {
        if (token.length() > 4 && token.endsWith("ing")) {
            return token.substring(0, token.length() - 3);
        }
        if (token.length() > 3 && token.endsWith("ed")) {
            return token.substring(0, token.length() - 2);
        }
        if (token.length() > 3 && token.endsWith("s") && !token.endsWith("ss")) {
            return token.substring(0, token.length() - 1);
        }
        return token;
    }

    private String extractQuestion(String userPrompt) {
        Matcher m = QUESTION_PATTERN.matcher(userPrompt);
        return m.find() ? m.group(1).trim() : userPrompt;
    }

    private List<Excerpt> extractExcerpts(String userPrompt) {
        List<Excerpt> list = new ArrayList<>();
        Matcher m = EXCERPT_PATTERN.matcher(userPrompt);
        while (m.find()) {
            list.add(new Excerpt(Integer.parseInt(m.group(1)), m.group(3).trim()));
        }
        return list;
    }

    private int estimateTokens(String text) {
        if (text == null || text.isEmpty()) {
            return 1;
        }
        return Math.max(1, (int) Math.ceil(text.length() / 4.5));
    }

    private byte[] sha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return md.digest(input.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private record Excerpt(int index, String content) {
    }

    private record ScoredSentence(int excerptIndex, String sentence, long overlap) {
    }
}

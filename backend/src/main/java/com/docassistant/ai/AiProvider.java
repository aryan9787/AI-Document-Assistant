package com.docassistant.ai;

public interface AiProvider {

    String providerName();

    String embeddingModelId();

    String answerModelId();

    EmbeddingResult embed(String text);

    AnswerResult generateAnswer(String systemPrompt, String userPrompt, int maxOutputTokens);

    record EmbeddingResult(
            float[] vector,
            int inputTokens,
            String modelId
    ) {
    }

    record AnswerResult(
            String answerText,
            int inputTokens,
            int outputTokens,
            String modelId
    ) {
    }
}

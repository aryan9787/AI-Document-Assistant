package com.docassistant.ai;

import com.docassistant.api.error.ApiException;
import com.docassistant.config.AppProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsCredentials;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ConversationRole;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseRequest;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseResponse;
import software.amazon.awssdk.services.bedrockruntime.model.InferenceConfiguration;
import software.amazon.awssdk.services.bedrockruntime.model.InvokeModelRequest;
import software.amazon.awssdk.services.bedrockruntime.model.InvokeModelResponse;
import software.amazon.awssdk.services.bedrockruntime.model.Message;
import software.amazon.awssdk.services.bedrockruntime.model.SystemContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.TokenUsage;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * AWS Bedrock implementation using AWS SDK for Java v2:
 * - Embeddings: Amazon Titan Text Embeddings V2 (InvokeModel)
 * - Answers: Amazon Nova text model (Converse API)
 * Uses the AWS Default Credential Provider Chain (IAM role, AWS_PROFILE, or env vars).
 * Never logs document contents, prompts, or credentials.
 */
@Component
public class BedrockAiProvider implements AiProvider {

    private static final Logger log = LoggerFactory.getLogger(BedrockAiProvider.class);

    private final AppProperties properties;
    private final ObjectMapper objectMapper;
    private volatile BedrockRuntimeClient client;

    public BedrockAiProvider(AppProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    public String providerName() {
        return "BEDROCK";
    }

    @Override
    public String embeddingModelId() {
        return properties.getAi().getEmbeddingModelId();
    }

    @Override
    public String answerModelId() {
        return properties.getAi().getAnswerModelId();
    }

    /**
     * Checks whether non-blank AWS credentials are available via standard environment variables
     * (AWS_ACCESS_KEY_ID + AWS_SECRET_ACCESS_KEY) or the AWS Default Credentials Provider Chain.
     * Never logs or exposes credential values.
     */
    public boolean hasConfiguredCredentials() {
        String accessKey = System.getenv("AWS_ACCESS_KEY_ID");
        String secretKey = System.getenv("AWS_SECRET_ACCESS_KEY");
        if (accessKey != null && !accessKey.isBlank() && secretKey != null && !secretKey.isBlank()) {
            return true;
        }
        try (DefaultCredentialsProvider provider = DefaultCredentialsProvider.create()) {
            AwsCredentials creds = provider.resolveCredentials();
            return creds != null
                    && creds.accessKeyId() != null && !creds.accessKeyId().isBlank()
                    && creds.secretAccessKey() != null && !creds.secretAccessKey().isBlank();
        } catch (RuntimeException ex) {
            return false;
        }
    }

    @Override
    public EmbeddingResult embed(String text) {
        assertBedrockEnabled();
        String modelId = embeddingModelId();
        int dimensions = properties.getAi().getEmbeddingDimensions();

        try {
            ObjectNode payload = objectMapper.createObjectNode();
            payload.put("inputText", text);
            payload.put("dimensions", dimensions);
            payload.put("normalize", true);

            InvokeModelRequest request = InvokeModelRequest.builder()
                    .modelId(modelId)
                    .contentType("application/json")
                    .accept("application/json")
                    .body(SdkBytes.fromString(objectMapper.writeValueAsString(payload), StandardCharsets.UTF_8))
                    .build();

            InvokeModelResponse response = getClient().invokeModel(request);
            JsonNode root = objectMapper.readTree(response.body().asUtf8String());
            JsonNode embeddingNode = root.path("embedding");
            if (!embeddingNode.isArray() || embeddingNode.size() != dimensions) {
                throw new IllegalStateException("Unexpected Bedrock embedding vector size: " + embeddingNode.size());
            }

            float[] vector = new float[dimensions];
            for (int i = 0; i < dimensions; i++) {
                vector[i] = (float) embeddingNode.get(i).asDouble();
            }
            int inputTokens = root.path("inputTextTokenCount").asInt(Math.max(1, text.length() / 4));
            return new EmbeddingResult(vector, inputTokens, modelId);
        } catch (ApiException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to serialize/parse Bedrock embedding payload", ex);
        }
    }

    @Override
    public AnswerResult generateAnswer(String systemPrompt, String userPrompt, int maxOutputTokens) {
        assertBedrockEnabled();
        String modelId = answerModelId();

        ConverseRequest request = ConverseRequest.builder()
                .modelId(modelId)
                .system(SystemContentBlock.fromText(systemPrompt))
                .messages(Message.builder()
                        .role(ConversationRole.USER)
                        .content(ContentBlock.fromText(userPrompt))
                        .build())
                .inferenceConfig(InferenceConfiguration.builder()
                        .maxTokens(maxOutputTokens)
                        .temperature(0.0f)
                        .build())
                .build();

        ConverseResponse response = getClient().converse(request);
        StringBuilder sb = new StringBuilder();
        if (response.output() != null && response.output().message() != null) {
            for (ContentBlock block : response.output().message().content()) {
                if (block.text() != null) {
                    sb.append(block.text());
                }
            }
        }

        TokenUsage usage = response.usage();
        int inputTokens = usage != null && usage.inputTokens() != null ? usage.inputTokens() : 0;
        int outputTokens = usage != null && usage.outputTokens() != null ? usage.outputTokens() : 0;

        return new AnswerResult(sb.toString().trim(), inputTokens, outputTokens, modelId);
    }

    private void assertBedrockEnabled() {
        if (!properties.getAi().isBedrockEnabled()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "BEDROCK_DISABLED",
                    "AWS Bedrock calls are currently disabled by configuration.");
        }
    }

    private BedrockRuntimeClient getClient() {
        BedrockRuntimeClient local = client;
        if (local == null) {
            synchronized (this) {
                local = client;
                if (local == null) {
                    String region = properties.getAi().getAwsRegion();
                    log.info("Initializing BedrockRuntimeClient for region {}", region);
                    local = BedrockRuntimeClient.builder()
                            .region(Region.of(region))
                            .build();
                    client = local;
                }
            }
        }
        return local;
    }

    @PreDestroy
    public void close() {
        BedrockRuntimeClient local = client;
        if (local != null) {
            local.close();
        }
    }
}

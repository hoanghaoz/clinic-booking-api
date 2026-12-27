package com.se100.clinic.assistant;

import com.google.genai.Client;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.HttpRetryOptions;
import java.time.Duration;
import java.util.Map;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Builds one model per provider. Spring AI's own models are switched off ({@code
 * spring.ai.model.chat=none}), so these are the only ones. A blank key does not stop startup; only
 * calls to that provider fail.
 */
@Configuration
class AiProviderConfig {
  private static final double TEMPERATURE = 0.3;
  private static final Duration CLOUD_TIMEOUT = Duration.ofSeconds(20);
  // A model running on a laptop CPU needs far longer than a hosted one.
  private static final Duration LOCAL_TIMEOUT = Duration.ofSeconds(60);

  @Bean
  AiProvider groqProvider(
      @Value("${spring.ai.openai.base-url}") String url,
      @Value("${spring.ai.openai.api-key}") String key,
      @Value("${spring.ai.openai.chat.model}") String model) {
    // Spring AI sends the reasoning back after a tool call, which Groq rejects.
    return openAiCompatible(ProviderCode.GROQ, url, key, model, Map.of("include_reasoning", false));
  }

  @Bean
  AiProvider deepseekProvider(
      @Value("${app.assistant.deepseek.base-url}") String url,
      @Value("${app.assistant.deepseek.api-key}") String key,
      @Value("${app.assistant.deepseek.model}") String model) {
    // Thinking is on by default, and then DeepSeek rejects the call after a tool result unless the
    // reasoning is sent back in its own field.
    return openAiCompatible(
        ProviderCode.DEEPSEEK, url, key, model, Map.of("thinking", Map.of("type", "disabled")));
  }

  @Bean
  AiProvider ollamaProvider(
      @Value("${spring.ai.ollama.base-url}") String url,
      @Value("${spring.ai.ollama.chat.model}") String model,
      @Value("${spring.ai.ollama.chat.num-ctx}") int contextSize) {
    JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory();
    requests.setReadTimeout(LOCAL_TIMEOUT);
    return AiProvider.create(
        ProviderCode.OLLAMA,
        OllamaChatModel.builder()
            .ollamaApi(
                OllamaApi.builder()
                    .baseUrl(url)
                    .restClientBuilder(RestClient.builder().requestFactory(requests))
                    .build())
            .retryTemplate(noRetry())
            .options(
                OllamaChatOptions.builder()
                    .model(model)
                    .numCtx(contextSize)
                    .temperature(TEMPERATURE)
                    .build())
            .build());
  }

  @Bean
  AiProvider geminiProvider(
      @Value("${spring.ai.google.genai.api-key}") String key,
      @Value("${spring.ai.google.genai.chat.model}") String model,
      @Value("${app.assistant.gemini-base-url:}") String url) {
    HttpOptions.Builder http =
        HttpOptions.builder()
            .timeout((int) CLOUD_TIMEOUT.toMillis())
            .retryOptions(HttpRetryOptions.builder().attempts(1).build());
    if (!url.isBlank()) {
      http.baseUrl(url);
    }
    return AiProvider.create(
        ProviderCode.GEMINI,
        GoogleGenAiChatModel.builder()
            .genAiClient(Client.builder().apiKey(key).httpOptions(http.build()).build())
            .retryTemplate(noRetry())
            .options(GoogleGenAiChatOptions.builder().model(model).temperature(TEMPERATURE).build())
            .build());
  }

  /** Several hosted providers speak the OpenAI protocol; only their extra fields differ. */
  private static AiProvider openAiCompatible(
      ProviderCode code, String url, String key, String model, Map<String, Object> extraBody) {
    return AiProvider.create(
        code,
        OpenAiChatModel.builder()
            .options(
                OpenAiChatOptions.builder()
                    .baseUrl(url)
                    .apiKey(key)
                    .model(model)
                    .temperature(TEMPERATURE)
                    .extraBody(extraBody)
                    .timeout(CLOUD_TIMEOUT)
                    // Moving on to the next provider replaces the SDK's own retries.
                    .maxRetries(0)
                    .build())
            .build());
  }

  /** The libraries retry on their own for minutes; moving to the next provider replaces that. */
  private static RetryTemplate noRetry() {
    return new RetryTemplate(RetryPolicy.withMaxRetries(0));
  }
}

package com.se100.clinic.assistant;

import com.google.genai.Client;
import java.time.Duration;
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

/**
 * Builds one model per provider. Spring AI's own models are switched off ({@code
 * spring.ai.model.chat=none}), so these are the only ones. A blank key does not stop startup; only
 * calls to that provider fail.
 */
@Configuration
class AiProviderConfig {
  private static final double TEMPERATURE = 0.3;
  private static final Duration GROQ_TIMEOUT = Duration.ofSeconds(20);

  @Bean
  AiProvider groqProvider(
      @Value("${spring.ai.openai.base-url}") String url,
      @Value("${spring.ai.openai.api-key}") String key,
      @Value("${spring.ai.openai.chat.model}") String model) {
    return AiProvider.create(
        ProviderCode.GROQ,
        OpenAiChatModel.builder()
            .options(
                OpenAiChatOptions.builder()
                    .baseUrl(url)
                    .apiKey(key)
                    .model(model)
                    .temperature(TEMPERATURE)
                    .timeout(GROQ_TIMEOUT)
                    // Moving on to the next provider replaces the SDK's own retries.
                    .maxRetries(0)
                    .build())
            .build());
  }

  @Bean
  AiProvider ollamaProvider(
      @Value("${spring.ai.ollama.base-url}") String url,
      @Value("${spring.ai.ollama.chat.model}") String model,
      @Value("${spring.ai.ollama.chat.num-ctx}") int contextSize) {
    return AiProvider.create(
        ProviderCode.OLLAMA,
        OllamaChatModel.builder()
            .ollamaApi(OllamaApi.builder().baseUrl(url).build())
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
      @Value("${spring.ai.google.genai.chat.model}") String model) {
    return AiProvider.create(
        ProviderCode.GEMINI,
        GoogleGenAiChatModel.builder()
            .genAiClient(Client.builder().apiKey(key).build())
            .options(GoogleGenAiChatOptions.builder().model(model).temperature(TEMPERATURE).build())
            .build());
  }
}

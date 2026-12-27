package com.se100.clinic.assistant;

import static java.util.stream.Collectors.toMap;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.se100.clinic.AbstractIntegrationTest;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Every provider is pointed at a local fake server; nothing leaves the machine. */
class AiProviderConfigIntegrationTest extends AbstractIntegrationTest {
  private static final List<String> REQUESTS = new CopyOnWriteArrayList<>();
  private static final AtomicBoolean FAILING = new AtomicBoolean();
  private static final HttpServer SERVER = startServer();

  @Autowired private List<AiProvider> providers;
  @Autowired private ObjectProvider<ChatModel> springModels;

  @DynamicPropertySource
  static void providerSettings(DynamicPropertyRegistry registry) {
    String url = "http://127.0.0.1:" + SERVER.getAddress().getPort();
    registry.add("spring.ai.openai.base-url", () -> url + "/openai/v1");
    registry.add("spring.ai.openai.api-key", () -> "test-groq-key");
    registry.add("spring.ai.openai.chat.model", () -> "test-groq-model");
    registry.add("spring.ai.ollama.base-url", () -> url);
    registry.add("spring.ai.ollama.chat.model", () -> "test-ollama-model");
    registry.add("app.assistant.gemini-base-url", () -> url);
    registry.add("spring.ai.google.genai.api-key", () -> "test-gemini-key");
    registry.add("spring.ai.google.genai.chat.model", () -> "test-gemini-model");
    registry.add("app.assistant.deepseek.base-url", () -> url + "/deepseek");
    registry.add("app.assistant.deepseek.api-key", () -> "test-deepseek-key");
    registry.add("app.assistant.deepseek.model", () -> "test-deepseek-model");
  }

  @BeforeEach
  void forgetRequests() {
    REQUESTS.clear();
    FAILING.set(false);
  }

  @Test
  void startup_shouldBuildOneProviderPerCode_eachWithItsOwnKindOfModel() {
    Map<ProviderCode, String> kinds =
        providers.stream()
            .collect(toMap(AiProvider::code, p -> p.model().getClass().getSimpleName()));

    assertThat(kinds)
        .containsExactlyInAnyOrderEntriesOf(
            Map.of(
                ProviderCode.GROQ, "OpenAiChatModel",
                ProviderCode.OLLAMA, "OllamaChatModel",
                ProviderCode.GEMINI, "GoogleGenAiChatModel",
                ProviderCode.DEEPSEEK, "OpenAiChatModel"));
  }

  @Test
  void startup_shouldLeaveSpringAiModelsOff() {
    assertThat(springModels.stream()).isEmpty();
  }

  @Test
  void groq_shouldCallItsConfiguredAddressAndModel() {
    assertThat(model(ProviderCode.GROQ).call("hello")).isEqualTo("from groq");

    assertThat(REQUESTS)
        .singleElement()
        .asString()
        .startsWith("/openai/v1/chat/completions Bearer test-groq-key ")
        .contains("\"test-groq-model\"");
  }

  @Test
  void ollama_shouldCallItsOwnAddressAndModel() {
    assertThat(model(ProviderCode.OLLAMA).call("hello")).isEqualTo("from ollama");

    assertThat(REQUESTS)
        .singleElement()
        .asString()
        .startsWith("/api/chat ")
        .contains("\"test-ollama-model\"", "\"num_ctx\":8192");
  }

  @Test
  void gemini_shouldCallItsConfiguredAddressAndModel() {
    assertThat(model(ProviderCode.GEMINI).call("hello")).isEqualTo("from gemini");

    assertThat(REQUESTS)
        .singleElement()
        .asString()
        .contains("/models/test-gemini-model:generateContent");
  }

  /**
   * DeepSeek thinks by default and then demands the reasoning back after a tool call, which Spring
   * AI does not do the way it expects.
   */
  @Test
  void deepseek_shouldCallItsOwnAddressAndModel_withThinkingOff() {
    model(ProviderCode.DEEPSEEK).call("hello");

    assertThat(REQUESTS)
        .singleElement()
        .asString()
        .startsWith("/deepseek/chat/completions Bearer test-deepseek-key ")
        .contains("\"test-deepseek-model\"", "\"thinking\":{\"type\":\"disabled\"}");
  }

  /** A library that retries on its own would keep the patient waiting before the next provider. */
  @ParameterizedTest
  @EnumSource(ProviderCode.class)
  @Timeout(30)
  void aFailingProvider_shouldBeCalledOnce(ProviderCode code) {
    FAILING.set(true);

    assertThatThrownBy(() -> model(code).call("hello")).isInstanceOf(RuntimeException.class);

    assertThat(REQUESTS).hasSize(1);
  }

  private ChatModel model(ProviderCode code) {
    return providers.stream().filter(p -> p.code() == code).findFirst().orElseThrow().model();
  }

  private static HttpServer startServer() {
    try {
      HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      server.createContext(
          "/",
          exchange -> {
            String path = exchange.getRequestURI().getPath();
            String body =
                new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            REQUESTS.add(
                path + " " + exchange.getRequestHeaders().getFirst("Authorization") + " " + body);
            String text =
                path.equals("/api/chat")
                    ? ollamaAnswer()
                    : path.endsWith(":generateContent") ? geminiAnswer() : openAiAnswer();
            byte[] answer =
                (FAILING.get() ? "{\"error\":\"down\"}" : text).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(FAILING.get() ? 500 : 200, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
          });
      server.start();
      return server;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static String openAiAnswer() {
    return """
    {"id":"c1","object":"chat.completion","created":1,"model":"test-groq-model",
     "choices":[{"index":0,"finish_reason":"stop","logprobs":null,
       "message":{"role":"assistant","content":"from groq","refusal":null}}],
     "usage":{"prompt_tokens":1,"completion_tokens":1,"total_tokens":2}}
    """;
  }

  private static String geminiAnswer() {
    return """
    {"candidates":[{"content":{"role":"model","parts":[{"text":"from gemini"}]},
       "finishReason":"STOP","index":0}],
     "usageMetadata":{"promptTokenCount":1,"candidatesTokenCount":1,"totalTokenCount":2},
     "modelVersion":"test-gemini-model","responseId":"r1"}
    """;
  }

  private static String ollamaAnswer() {
    return """
    {"model":"test-ollama-model","created_at":"2026-01-01T00:00:00Z",
     "message":{"role":"assistant","content":"from ollama"},"done":true,"done_reason":"stop"}
    """;
  }
}

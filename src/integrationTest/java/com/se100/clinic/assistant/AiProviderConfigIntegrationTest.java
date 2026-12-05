package com.se100.clinic.assistant;

import static java.util.stream.Collectors.toMap;
import static org.assertj.core.api.Assertions.assertThat;

import com.se100.clinic.AbstractIntegrationTest;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Groq and Ollama are pointed at a local fake server; nothing leaves the machine. */
class AiProviderConfigIntegrationTest extends AbstractIntegrationTest {
  private static final List<String> REQUESTS = new CopyOnWriteArrayList<>();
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
  }

  @BeforeEach
  void forgetRequests() {
    REQUESTS.clear();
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
                ProviderCode.GEMINI, "GoogleGenAiChatModel"));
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
            byte[] answer =
                (path.equals("/api/chat") ? ollamaAnswer() : openAiAnswer())
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, answer.length);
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

  private static String ollamaAnswer() {
    return """
    {"model":"test-ollama-model","created_at":"2026-01-01T00:00:00Z",
     "message":{"role":"assistant","content":"from ollama"},"done":true,"done_reason":"stop"}
    """;
  }
}

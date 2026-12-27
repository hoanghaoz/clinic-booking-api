package com.se100.clinic.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import com.se100.clinic.AbstractIntegrationTest;
import com.se100.clinic.assistant.AssistantDtos.ChatMessage;
import com.se100.clinic.assistant.AssistantDtos.ChatRequest;
import com.se100.clinic.assistant.AssistantDtos.ChatRole;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * A whole tool round for each provider's protocol: the fake server asks for a tool, the application
 * runs it against the real database and sends the result back.
 */
@TestPropertySource(properties = "app.assistant.providers=groq")
class ClinicToolIntegrationTest extends AbstractIntegrationTest {
  private static final Long USER_ID = 1L;
  private static final List<String> REQUESTS = new CopyOnWriteArrayList<>();
  private static final AtomicReference<String> KEYWORD = new AtomicReference<>();
  // The tool the fake model asks for, and its arguments as JSON.
  private static final AtomicReference<String> TOOL = new AtomicReference<>();
  private static final AtomicReference<String> ARGUMENTS = new AtomicReference<>();
  private static final HttpServer SERVER = startServer();

  @Autowired private List<AiProvider> providers;
  @Autowired private ClinicTool clinicTool;
  @Autowired private AssistantService assistant;
  @Autowired private JdbcTemplate jdbc;

  @DynamicPropertySource
  static void providerSettings(DynamicPropertyRegistry registry) {
    String url = "http://127.0.0.1:" + SERVER.getAddress().getPort();
    registry.add("spring.ai.openai.base-url", () -> url + "/openai/v1");
    registry.add("spring.ai.openai.api-key", () -> "test-groq-key");
    registry.add("spring.ai.openai.chat.model", () -> "test-model");
    registry.add("spring.ai.ollama.base-url", () -> url);
    registry.add("spring.ai.ollama.chat.model", () -> "test-model");
    registry.add("app.assistant.gemini-base-url", () -> url);
    registry.add("spring.ai.google.genai.api-key", () -> "test-gemini-key");
    registry.add("spring.ai.google.genai.chat.model", () -> "test-model");
    registry.add("app.assistant.deepseek.base-url", () -> url + "/deepseek");
    registry.add("app.assistant.deepseek.api-key", () -> "test-deepseek-key");
    registry.add("app.assistant.deepseek.model", () -> "test-model");
  }

  @BeforeEach
  void addASpecialty() {
    REQUESTS.clear();
    String suffix = UUID.randomUUID().toString().substring(0, 8);
    jdbc.update(
        "insert into specialties (code, name) values (?, ?)", "T_" + suffix, "Khoa " + suffix);
    KEYWORD.set(suffix);
    TOOL.set("list_specialties");
    ARGUMENTS.set("{\"keyword\":\"" + suffix + "\"}");
  }

  @ParameterizedTest
  @EnumSource(ProviderCode.class)
  @Timeout(30)
  void aToolRound_shouldSendDatabaseRowsBackToTheModel(ProviderCode code) {
    var model = providers.stream().filter(p -> p.code() == code).findFirst().orElseThrow().model();

    String reply =
        ChatClient.create(model).prompt().user("hello").tools(clinicTool).call().content();

    assertThat(reply).isEqualTo("done");
    assertThat(REQUESTS).hasSize(2);
    assertThat(REQUESTS.getFirst()).contains("list_clinics", "list_specialties");
    assertThat(REQUESTS.getLast()).contains("Khoa " + KEYWORD.get());
    if (code == ProviderCode.OLLAMA) {
      // Attaching tools must not drop the configured context window.
      assertThat(REQUESTS).allMatch(r -> r.contains("\"num_ctx\":8192"));
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"00000000-0000-0000-0000-000000000000", "not-a-uuid"})
  @Timeout(30)
  void aToolThatCannotAnswer_shouldTellTheModel_insteadOfFailingTheChat(String publicId) {
    TOOL.set("get_package");
    ARGUMENTS.set("{\"publicId\":\"" + publicId + "\"}");

    var response =
        assistant.chat(
            USER_ID,
            "203.0.113.5",
            new ChatRequest(List.of(new ChatMessage(ChatRole.USER, "Gói này?"))));

    assertThat(response.reply()).isEqualTo("done");
    assertThat(REQUESTS).hasSize(2);
  }

  @Test
  @Timeout(30)
  void chat_shouldOfferEveryTool() {
    var response =
        assistant.chat(
            USER_ID,
            "203.0.113.5",
            new ChatRequest(List.of(new ChatMessage(ChatRole.USER, "Có khoa nào?"))));

    assertThat(response.reply()).isEqualTo("done");
    assertThat(REQUESTS.getFirst())
        .contains(
            "list_clinics",
            "list_specialties",
            "search_packages",
            "get_package",
            "find_slots",
            "show_slots");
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
            REQUESTS.add(body);
            // Groq refuses its own reasoning when it is sent back with the conversation.
            boolean refused = body.contains("reasoning_content");
            byte[] answer =
                (refused
                        ? "{\"error\":{\"message\":\"property 'reasoning_content' is unsupported\"}}"
                        : answer(path, body, REQUESTS.size() == 1))
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(refused ? 400 : 200, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
          });
      server.start();
      return server;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** The first answer asks for the tool in {@code TOOL}; the one after it is plain text. */
  private static String answer(String path, String request, boolean askForTool) {
    String name = TOOL.get();
    String arguments = ARGUMENTS.get();
    if (path.equals("/api/chat")) {
      String message =
          askForTool
              ? "\"content\":\"\",\"tool_calls\":[{\"function\":{\"name\":\""
                  + name
                  + "\",\"arguments\":"
                  + arguments
                  + "}}]"
              : "\"content\":\"done\"";
      return "{\"model\":\"test-model\",\"created_at\":\"2026-01-01T00:00:00Z\",\"message\":"
          + "{\"role\":\"assistant\","
          + message
          + "},\"done\":true,\"done_reason\":\"stop\"}";
    }
    if (path.endsWith(":generateContent")) {
      String part =
          askForTool
              ? "{\"functionCall\":{\"name\":\"" + name + "\",\"args\":" + arguments + "}}"
              : "{\"text\":\"done\"}";
      return "{\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":["
          + part
          + "]},\"finishReason\":\"STOP\",\"index\":0}],\"usageMetadata\":{\"promptTokenCount\":1,"
          + "\"candidatesTokenCount\":1,\"totalTokenCount\":2},\"modelVersion\":\"test-model\","
          + "\"responseId\":\"r\"}";
    }
    String message =
        askForTool
            ? "\"content\":null,\"tool_calls\":[{\"id\":\"t1\",\"type\":\"function\",\"function\":"
                + "{\"name\":\""
                + name
                + "\",\"arguments\":\""
                + arguments.replace("\"", "\\\"")
                + "\"}}]"
            : "\"content\":\"done\"";
    // Like Groq's and DeepSeek's reasoning models, which add their reasoning unless asked not to.
    if (!request.contains("\"include_reasoning\":false")
        && !request.contains("\"thinking\":{\"type\":\"disabled\"}")) {
      message = "\"reasoning\":\"thinking\"," + message;
    }
    return "{\"id\":\"c\",\"object\":\"chat.completion\",\"created\":1,\"model\":\"test-model\","
        + "\"choices\":[{\"index\":0,\"finish_reason\":\""
        + (askForTool ? "tool_calls" : "stop")
        + "\",\"logprobs\":null,\"message\":{\"role\":\"assistant\",\"refusal\":null,"
        + message
        + "}}],\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1,\"total_tokens\":2}}";
  }
}

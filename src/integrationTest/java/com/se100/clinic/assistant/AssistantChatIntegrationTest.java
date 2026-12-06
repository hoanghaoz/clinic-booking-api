package com.se100.clinic.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import com.se100.clinic.AbstractIntegrationTest;
import com.se100.clinic.ScheduleTestData;
import com.se100.clinic.auth.JwtTokenService;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/** The whole path over HTTP: Ollama is listed first and is down, so Groq answers. */
@TestPropertySource(
    properties = {
      "app.security.jwt.enabled=true",
      "app.security.jwt.secret=test-only-random-key-0123456789-abcdef",
      "app.assistant.providers=ollama,groq"
    })
class AssistantChatIntegrationTest extends AbstractIntegrationTest {
  private static final List<String> PATHS = new CopyOnWriteArrayList<>();
  private static final HttpServer SERVER = startServer();

  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtTokenService jwt;

  @DynamicPropertySource
  static void providerSettings(DynamicPropertyRegistry registry) {
    String url = "http://127.0.0.1:" + SERVER.getAddress().getPort();
    registry.add("spring.ai.openai.base-url", () -> url + "/openai/v1");
    registry.add("spring.ai.openai.api-key", () -> "test-groq-key");
    registry.add("spring.ai.ollama.base-url", () -> url);
  }

  @Test
  @Timeout(30)
  @SuppressWarnings("unchecked")
  void chat_shouldAnswerFromTheNextProvider_whenTheFirstIsDown() {
    long user =
        ScheduleTestData.user(jdbc, "chat_" + UUID.randomUUID(), "test-password", "PATIENT");
    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth(
        jwt.issue(
                jdbc.queryForObject(
                    "select public_id::text from users where id = ?", String.class, user))
            .accessToken());

    var response =
        restTemplate.exchange(
            "/api/v1/assistant/chat",
            HttpMethod.POST,
            new HttpEntity<>(
                Map.of(
                    "messages",
                    List.of(Map.of("role", "USER", "content", "Tuần sau tôi muốn đi khám"))),
                headers),
            new ParameterizedTypeReference<Map<String, Object>>() {});

    assertThat(response.getStatusCode().value()).isEqualTo(200);
    assertThat(response.getHeaders().getCacheControl()).contains("no-store");
    assertThat((Map<String, Object>) response.getBody().get("data"))
        .containsEntry("reply", "Chào bạn")
        .containsEntry("slots", List.of());
    assertThat(PATHS).containsExactly("/api/chat", "/openai/v1/chat/completions");
  }

  private static HttpServer startServer() {
    try {
      HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      server.createContext(
          "/",
          exchange -> {
            String path = exchange.getRequestURI().getPath();
            exchange.getRequestBody().readAllBytes();
            PATHS.add(path);
            boolean down = path.equals("/api/chat");
            byte[] answer =
                (down
                        ? "{\"error\":\"down\"}"
                        : """
                          {"id":"c1","object":"chat.completion","created":1,"model":"m",
                           "choices":[{"index":0,"finish_reason":"stop","logprobs":null,
                             "message":{"role":"assistant","content":"Chào bạn","refusal":null}}],
                           "usage":{"prompt_tokens":1,"completion_tokens":1,"total_tokens":2}}
                          """)
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(down ? 500 : 200, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
          });
      server.start();
      return server;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}

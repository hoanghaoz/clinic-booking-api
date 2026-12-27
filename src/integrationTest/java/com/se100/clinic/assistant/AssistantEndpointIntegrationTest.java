package com.se100.clinic.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import com.se100.clinic.AbstractIntegrationTest;
import com.se100.clinic.ScheduleTestData;
import com.se100.clinic.auth.JwtTokenService;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

@SuppressWarnings("unchecked")
@TestPropertySource(
    properties = {
      "app.security.jwt.enabled=true",
      "app.security.jwt.secret=test-only-random-key-0123456789-abcdef"
    })
class AssistantEndpointIntegrationTest extends AbstractIntegrationTest {
  private static final String CHAT = "/api/v1/assistant/chat";

  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtTokenService jwt;

  /** 503 and not 401: the question gets through to the providers, of which the tests have none. */
  @Test
  void chat_shouldLetAGuestAsk() {
    var response = chat(null, valid());

    assertThat(response.getStatusCode().value()).isEqualTo(503);
    assertThat(response.getBody()).containsEntry("code", "ASSISTANT_NOT_CONFIGURED");
  }

  @Test
  void chat_shouldStillRefuseABadToken() {
    var response = chat("not-a-token", valid());

    assertThat(response.getStatusCode().value()).isEqualTo(401);
    assertThat(response.getBody()).containsEntry("code", "AUTH_REQUIRED");
  }

  @Test
  void chat_shouldBeForbidden_whenCallerIsNotAPatient() {
    var response = chat(token("MEDICAL_STAFF"), valid());

    assertThat(response.getStatusCode().value()).isEqualTo(403);
    assertThat(response.getBody()).containsEntry("code", "FORBIDDEN");
  }

  @Test
  void chat_shouldAnswerServiceUnavailable_whenNoApiKeyIsConfigured() {
    var response = chat(token("PATIENT"), valid());

    assertThat(response.getStatusCode().value()).isEqualTo(503);
    assertThat(response.getBody()).containsEntry("code", "ASSISTANT_NOT_CONFIGURED");
  }

  @Test
  void chat_shouldRejectInvalidMessages() {
    String token = token("PATIENT");
    Map<String, Object> ok = message("USER", "Xin chào");

    for (Object body :
        List.of(
            Map.of(),
            Map.of("messages", List.of()),
            Map.of("messages", Collections.nCopies(21, ok)),
            Map.of("messages", List.of(message("USER", "   "))),
            Map.of("messages", List.of(message("USER", "a".repeat(2001)))),
            Map.of("messages", List.of(Map.of("content", "Xin chào"))),
            Map.of("messages", Collections.singletonList(null)),
            Map.of("messages", List.of(message("SYSTEM", "Xin chào"))))) {
      var response = chat(token, body);

      assertThat(response.getStatusCode().value()).as(body.toString()).isEqualTo(400);
    }
  }

  @Test
  void chat_shouldDocumentItsStatuses() {
    var docs = request(HttpMethod.GET, "/v3/api-docs", token("PATIENT"), null).getBody();
    var paths = (Map<String, Object>) docs.get("paths");
    var operation = (Map<String, Object>) ((Map<String, Object>) paths.get(CHAT)).get("post");
    var responses = (Map<String, Object>) operation.get("responses");

    assertThat(responses).containsKeys("200", "429", "503");
    assertThat(responses.get("200").toString()).contains("ApiResultChatReply");
    assertThat(responses.get("503").toString())
        .contains("ASSISTANT_NOT_CONFIGURED", "ASSISTANT_UNAVAILABLE");
  }

  private static Map<String, Object> message(String role, String content) {
    return Map.of("role", role, "content", content);
  }

  private static Map<String, Object> valid() {
    return Map.of("messages", List.of(message("USER", "Tuần sau tôi muốn đi khám")));
  }

  private String token(String role) {
    long user = ScheduleTestData.user(jdbc, "bot_" + UUID.randomUUID(), "test-password", role);
    return jwt.issue(
            jdbc.queryForObject(
                "select public_id::text from users where id = ?", String.class, user))
        .accessToken();
  }

  private ResponseEntity<Map<String, Object>> chat(String token, Object body) {
    return request(HttpMethod.POST, CHAT, token, body);
  }

  private ResponseEntity<Map<String, Object>> request(
      HttpMethod method, String path, String token, Object body) {
    HttpHeaders headers = new HttpHeaders();
    if (token != null) {
      headers.setBearerAuth(token);
    }
    return restTemplate.exchange(
        path, method, new HttpEntity<>(body, headers), new ParameterizedTypeReference<>() {});
  }
}

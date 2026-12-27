package com.se100.clinic.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import com.se100.clinic.AbstractIntegrationTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

/** Without JWT the dev and test profiles let unlisted paths through; only the chat is open. */
class AssistantWithoutJwtIntegrationTest extends AbstractIntegrationTest {

  @Test
  void chat_shouldBeOpenToAGuest_whenJwtIsDisabled() {
    var response = post("/api/v1/assistant/chat");

    // A greeting needs no provider, so it is answered even though the tests have none.
    assertThat(response.getStatusCode().value()).isEqualTo(200);
  }

  @Test
  void otherAssistantPaths_shouldStayClosed_whenJwtIsDisabled() {
    var response = post("/api/v1/assistant/anything-else");

    assertThat(response.getStatusCode().value()).isEqualTo(401);
    assertThat(response.getBody()).containsEntry("code", "AUTH_REQUIRED");
  }

  private ResponseEntity<Map<String, Object>> post(String path) {
    return restTemplate.exchange(
        path,
        HttpMethod.POST,
        new HttpEntity<>(
            Map.of("messages", List.of(Map.of("role", "USER", "content", "Xin chào")))),
        new ParameterizedTypeReference<Map<String, Object>>() {});
  }
}

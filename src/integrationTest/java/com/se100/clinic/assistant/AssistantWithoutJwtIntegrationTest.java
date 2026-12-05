package com.se100.clinic.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import com.se100.clinic.AbstractIntegrationTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;

/** Without JWT the dev and test profiles let unlisted paths through; this one must stay closed. */
class AssistantWithoutJwtIntegrationTest extends AbstractIntegrationTest {

  @Test
  void chat_shouldRequireLogin_evenWhenJwtIsDisabled() {
    var response =
        restTemplate.exchange(
            "/api/v1/assistant/chat",
            HttpMethod.POST,
            new HttpEntity<>(
                Map.of("messages", List.of(Map.of("role", "USER", "content", "Xin chào")))),
            new ParameterizedTypeReference<Map<String, Object>>() {});

    assertThat(response.getStatusCode().value()).isEqualTo(401);
    assertThat(response.getBody()).containsEntry("code", "AUTH_REQUIRED");
  }
}

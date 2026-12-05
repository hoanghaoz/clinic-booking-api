package com.se100.clinic.assistant;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.se100.clinic.assistant.AssistantDtos.ChatMessage;
import com.se100.clinic.assistant.AssistantDtos.ChatRequest;
import com.se100.clinic.assistant.AssistantDtos.ChatRole;
import com.se100.clinic.shared.error.BusinessException;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;

class AssistantServiceTest {
  private static final ChatRequest REQUEST =
      new ChatRequest(List.of(new ChatMessage(ChatRole.USER, "Xin chào")));

  @Test
  void chat_shouldThrowNotConfigured_whenNoProviderIsSelected() {
    assertThatThrownBy(() -> new AssistantService(Optional.empty()).chat(REQUEST))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(AssistantErrorCode.ASSISTANT_NOT_CONFIGURED);
  }

  @Test
  void chat_shouldThrowUnavailable_untilTheModelIsWired() {
    var service = new AssistantService(Optional.of(mock(ChatModel.class)));

    assertThatThrownBy(() -> service.chat(REQUEST))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(AssistantErrorCode.ASSISTANT_UNAVAILABLE);
  }
}

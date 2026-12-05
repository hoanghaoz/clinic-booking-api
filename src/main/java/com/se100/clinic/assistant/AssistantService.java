package com.se100.clinic.assistant;

import com.se100.clinic.assistant.AssistantDtos.ChatReply;
import com.se100.clinic.assistant.AssistantDtos.ChatRequest;
import com.se100.clinic.shared.error.BusinessException;
import java.util.Optional;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.stereotype.Service;

@Service
public class AssistantService {
  private final boolean configured;

  /**
   * @param model the model of the provider picked by {@code spring.ai.model.chat}; empty when the
   *     provider is {@code none}
   */
  AssistantService(Optional<ChatModel> model) {
    this.configured = model.isPresent();
  }

  public ChatReply chat(ChatRequest request) {
    if (!configured) {
      throw new BusinessException(
          AssistantErrorCode.ASSISTANT_NOT_CONFIGURED, "Trợ lý AI chưa được cấu hình");
    }
    // The model call and its read-only tools are not written yet.
    throw new BusinessException(
        AssistantErrorCode.ASSISTANT_UNAVAILABLE, "Trợ lý AI chưa sẵn sàng");
  }
}

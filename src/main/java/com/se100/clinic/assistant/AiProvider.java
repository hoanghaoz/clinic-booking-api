package com.se100.clinic.assistant;

import org.springframework.ai.chat.model.ChatModel;

public record AiProvider(ProviderCode code, ChatModel model) {
  public static AiProvider create(ProviderCode code, ChatModel model) {
    return new AiProvider(code, model);
  }
}

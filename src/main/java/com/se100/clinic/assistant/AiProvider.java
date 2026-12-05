package com.se100.clinic.assistant;

import org.springframework.ai.chat.model.ChatModel;

record AiProvider(ProviderCode code, ChatModel model) {
  static AiProvider create(ProviderCode code, ChatModel model) {
    return new AiProvider(code, model);
  }
}

package com.se100.clinic.assistant;

import java.util.ArrayList;
import java.util.List;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

/** A provider that answers a fixed text, or fails, and remembers what it was asked. */
class FakeModels implements ChatModel {
  final List<Prompt> prompts = new ArrayList<>();
  private final String answer;

  private FakeModels(String answer) {
    this.answer = answer;
  }

  static FakeModels answering(String answer) {
    return new FakeModels(answer);
  }

  static FakeModels failing() {
    return new FakeModels(null);
  }

  AiProvider as(ProviderCode code) {
    return AiProvider.create(code, this);
  }

  @Override
  public ChatResponse call(Prompt prompt) {
    prompts.add(prompt);
    if (answer == null) {
      throw new IllegalStateException("provider is down");
    }
    return new ChatResponse(List.of(new Generation(new AssistantMessage(answer))));
  }
}

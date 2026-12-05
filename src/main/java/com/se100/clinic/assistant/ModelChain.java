package com.se100.clinic.assistant;

import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toMap;

import com.se100.clinic.shared.error.BusinessException;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** The providers to try, in the order of {@code app.assistant.providers}. */
@Slf4j
@Component
class ModelChain {
  private final List<AiProvider> chain;

  ModelChain(
      List<AiProvider> providers, @Value("${app.assistant.providers:}") List<ProviderCode> order) {
    Map<ProviderCode, AiProvider> byCode =
        providers.stream().collect(toMap(AiProvider::code, identity()));
    this.chain = order.stream().map(byCode::get).toList();
  }

  /**
   * Runs {@code attempt} on the first provider and moves to the next one when it throws. The
   * attempt starts from scratch each time, so it must only read.
   */
  <T> T call(Function<ChatClient, T> attempt) {
    if (chain.isEmpty()) {
      throw new BusinessException(
          AssistantErrorCode.ASSISTANT_NOT_CONFIGURED, "Trợ lý AI chưa được cấu hình");
    }
    for (AiProvider provider : chain) {
      try {
        return attempt.apply(ChatClient.create(provider.model()));
      } catch (BusinessException e) {
        // One of our own rules: another provider would not change the outcome.
        throw e;
      } catch (RuntimeException e) {
        // Only the type: a provider's message can repeat what the patient typed.
        log.warn("AI provider {} failed: {}", provider.code(), e.getClass().getSimpleName());
      }
    }
    throw new BusinessException(
        AssistantErrorCode.ASSISTANT_UNAVAILABLE, "Trợ lý AI đang bận, vui lòng thử lại");
  }
}

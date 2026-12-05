package com.se100.clinic.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.CommonErrorCode;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;

class ModelChainTest {

  @Test
  void call_shouldStopAtTheFirstProviderThatAnswers() {
    var groq = FakeModels.answering("from groq");
    var ollama = FakeModels.answering("from ollama");
    var chain = chain(List.of(ProviderCode.GROQ, ProviderCode.OLLAMA), groq, ollama);

    assertThat(chain.call(ModelChainTest::ask)).isEqualTo("from groq");
    assertThat(ollama.prompts).isEmpty();
  }

  @Test
  void call_shouldMoveToTheNextProvider_whenOneFails() {
    var groq = FakeModels.failing();
    var ollama = FakeModels.answering("from ollama");
    var chain = chain(List.of(ProviderCode.GROQ, ProviderCode.OLLAMA), groq, ollama);

    assertThat(chain.call(ModelChainTest::ask)).isEqualTo("from ollama");
    assertThat(groq.prompts).hasSize(1);
  }

  @Test
  void call_shouldFollowTheConfiguredOrder_notTheBeanOrder() {
    var groq = FakeModels.answering("from groq");
    var ollama = FakeModels.answering("from ollama");
    var chain = chain(List.of(ProviderCode.OLLAMA, ProviderCode.GROQ), groq, ollama);

    assertThat(chain.call(ModelChainTest::ask)).isEqualTo("from ollama");
  }

  @Test
  void call_shouldUseOnlyTheListedProviders() {
    var groq = FakeModels.failing();
    var ollama = FakeModels.answering("from ollama");
    var chain = chain(List.of(ProviderCode.GROQ), groq, ollama);

    assertCode(chain, AssistantErrorCode.ASSISTANT_UNAVAILABLE);
    assertThat(ollama.prompts).isEmpty();
  }

  @Test
  void call_shouldThrowUnavailable_whenEveryProviderFails() {
    var chain =
        chain(
            List.of(ProviderCode.GROQ, ProviderCode.OLLAMA),
            FakeModels.failing(),
            FakeModels.failing());

    assertCode(chain, AssistantErrorCode.ASSISTANT_UNAVAILABLE);
  }

  @Test
  void call_shouldThrowNotConfigured_whenNoProviderIsListed() {
    var chain = chain(List.of(), FakeModels.answering("a"), FakeModels.answering("b"));

    assertCode(chain, AssistantErrorCode.ASSISTANT_NOT_CONFIGURED);
  }

  @Test
  void call_shouldNotTryAnotherProvider_onABusinessError() {
    var ollama = FakeModels.answering("from ollama");
    var chain =
        chain(List.of(ProviderCode.GROQ, ProviderCode.OLLAMA), FakeModels.answering("g"), ollama);

    assertThatThrownBy(
            () ->
                chain.call(
                    client -> {
                      ask(client);
                      throw new BusinessException(CommonErrorCode.CONFLICT, "Lỗi nghiệp vụ");
                    }))
        .extracting("errorCode")
        .isEqualTo(CommonErrorCode.CONFLICT);
    assertThat(ollama.prompts).isEmpty();
  }

  private static ModelChain chain(List<ProviderCode> order, FakeModels groq, FakeModels ollama) {
    return new ModelChain(
        List.of(groq.as(ProviderCode.GROQ), ollama.as(ProviderCode.OLLAMA)), order);
  }

  private static String ask(ChatClient client) {
    return client.prompt().user("hello").call().content();
  }

  private static void assertCode(ModelChain chain, AssistantErrorCode code) {
    assertThatThrownBy(() -> chain.call(ModelChainTest::ask))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(code);
  }
}

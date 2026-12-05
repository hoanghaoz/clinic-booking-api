package com.se100.clinic.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.se100.clinic.assistant.AssistantDtos.ChatMessage;
import com.se100.clinic.assistant.AssistantDtos.ChatRequest;
import com.se100.clinic.assistant.AssistantDtos.ChatRole;
import com.se100.clinic.doctor.SpecialtyService;
import com.se100.clinic.facility.FacilitySchedulingService;
import com.se100.clinic.shared.error.BusinessException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;

class AssistantServiceTest {
  private static final ChatRequest REQUEST =
      new ChatRequest(
          List.of(
              new ChatMessage(ChatRole.USER, "Xin chào"),
              new ChatMessage(ChatRole.ASSISTANT, "Chào bạn"),
              new ChatMessage(ChatRole.USER, "Tôi đau đầu gối")));

  @Test
  void chat_shouldAnswerWithTheModelReply_andNoSlotsYet() {
    var reply = service(FakeModels.answering("Bạn nên đi khám")).chat(REQUEST);

    assertThat(reply.reply()).isEqualTo("Bạn nên đi khám");
    assertThat(reply.slots()).isEmpty();
  }

  @Test
  void chat_shouldSendTheRules_thenTheConversationInOrder() {
    var model = FakeModels.answering("ok");

    service(model).chat(REQUEST);

    List<Message> sent = model.prompts.getFirst().getInstructions();
    assertThat(sent)
        .extracting(Message::getMessageType)
        .containsExactly(
            MessageType.SYSTEM, MessageType.USER, MessageType.ASSISTANT, MessageType.USER);
    assertThat(sent.getFirst().getText()).contains("115", "chẩn đoán");
    assertThat(sent.subList(1, 4))
        .extracting(Message::getText)
        .containsExactly("Xin chào", "Chào bạn", "Tôi đau đầu gối");
  }

  @Test
  void chat_shouldTryTheNextProvider_whenTheReplyIsBlank() {
    var service =
        new AssistantService(
            new ModelChain(
                List.of(
                    FakeModels.answering("  ").as(ProviderCode.GROQ),
                    FakeModels.answering("from ollama").as(ProviderCode.OLLAMA)),
                List.of(ProviderCode.GROQ, ProviderCode.OLLAMA)),
            List.of(clinicTool()));

    assertThat(service.chat(REQUEST).reply()).isEqualTo("from ollama");
  }

  @Test
  void chat_shouldThrowUnavailable_whenNoProviderAnswers() {
    assertThatThrownBy(() -> service(FakeModels.failing()).chat(REQUEST))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(AssistantErrorCode.ASSISTANT_UNAVAILABLE);
  }

  private static AssistantService service(FakeModels model) {
    return new AssistantService(
        new ModelChain(List.of(model.as(ProviderCode.GROQ)), List.of(ProviderCode.GROQ)),
        List.of(clinicTool()));
  }

  private static ClinicTool clinicTool() {
    return new ClinicTool(mock(FacilitySchedulingService.class), mock(SpecialtyService.class));
  }
}

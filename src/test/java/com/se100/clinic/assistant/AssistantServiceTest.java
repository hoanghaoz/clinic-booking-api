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
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;

class AssistantServiceTest {
  private static final Long USER_ID = 7L;
  private static final String TIMEZONE = "Asia/Ho_Chi_Minh";
  private static final ChatRequest REQUEST =
      new ChatRequest(
          List.of(
              new ChatMessage(ChatRole.USER, "Xin chào"),
              new ChatMessage(ChatRole.ASSISTANT, "Chào bạn"),
              new ChatMessage(ChatRole.USER, "Tôi đau đầu gối")));

  @Test
  void chat_shouldAnswerWithTheModelReply_andNoSlotsYet() {
    var reply = service(FakeModels.answering("Bạn nên đi khám")).chat(USER_ID, REQUEST);

    assertThat(reply.reply()).isEqualTo("Bạn nên đi khám");
    assertThat(reply.slots()).isEmpty();
  }

  @Test
  void chat_shouldSendTheRules_thenTheConversationInOrder() {
    var model = FakeModels.answering("ok");

    service(model).chat(USER_ID, REQUEST);

    List<Message> sent = model.prompts.getFirst().getInstructions();
    assertThat(sent)
        .extracting(Message::getMessageType)
        .containsExactly(
            MessageType.SYSTEM, MessageType.USER, MessageType.ASSISTANT, MessageType.USER);
    assertThat(sent.getFirst().getText()).contains("115", "Never diagnose");
    assertThat(sent.subList(1, 4))
        .extracting(Message::getText)
        .containsExactly("Xin chào", "Chào bạn", "Tôi đau đầu gối");
  }

  @Test
  void chat_shouldAnswerAGreetingWithoutAskingTheModel() {
    var model = FakeModels.failing();
    var greeting = new ChatRequest(List.of(new ChatMessage(ChatRole.USER, "Xin chào!")));

    var reply = service(model).chat(USER_ID, greeting);

    assertThat(reply.reply()).contains("Xin chào");
    assertThat(reply.slots()).isEmpty();
    assertThat(model.prompts).isEmpty();
  }

  @Test
  void chat_shouldStillAskTheModel_whenAGreetingCarriesAQuestion() {
    var model = FakeModels.answering("Bạn nên khám Cơ xương khớp");
    var request =
        new ChatRequest(List.of(new ChatMessage(ChatRole.USER, "Chào bạn, tôi đau đầu gối")));

    assertThat(service(model).chat(USER_ID, request).reply())
        .isEqualTo("Bạn nên khám Cơ xương khớp");
    assertThat(model.prompts).hasSize(1);
  }

  @Test
  void chat_shouldTellTheModelWhatDayItIs() {
    var model = FakeModels.answering("ok");

    service(model).chat(USER_ID, REQUEST);

    String today = LocalDate.now(ZoneId.of(TIMEZONE)).toString();
    assertThat(model.prompts.getFirst().getInstructions().getFirst().getText()).contains(today);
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
            List.of(clinicTool()),
            TIMEZONE);

    assertThat(service.chat(USER_ID, REQUEST).reply()).isEqualTo("from ollama");
  }

  @Test
  void chat_shouldThrowUnavailable_whenNoProviderAnswers() {
    assertThatThrownBy(() -> service(FakeModels.failing()).chat(USER_ID, REQUEST))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(AssistantErrorCode.ASSISTANT_UNAVAILABLE);
  }

  private static AssistantService service(FakeModels model) {
    return new AssistantService(
        new ModelChain(List.of(model.as(ProviderCode.GROQ)), List.of(ProviderCode.GROQ)),
        List.of(clinicTool()),
        TIMEZONE);
  }

  private static ClinicTool clinicTool() {
    return new ClinicTool(mock(FacilitySchedulingService.class), mock(SpecialtyService.class));
  }
}

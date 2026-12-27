package com.se100.clinic.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.se100.clinic.assistant.AssistantDtos.ChatMessage;
import com.se100.clinic.assistant.AssistantDtos.ChatRequest;
import com.se100.clinic.assistant.AssistantDtos.ChatRole;
import com.se100.clinic.doctor.SpecialtyService;
import com.se100.clinic.facility.FacilitySchedulingService;
import com.se100.clinic.shared.error.BusinessException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.AssistantMessage.ToolCall;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.domain.PageImpl;

@ExtendWith(OutputCaptureExtension.class)
class AssistantServiceTest {
  private static final Long USER_ID = 7L;
  private static final String ADDRESS = "203.0.113.5";
  private static final String TIMEZONE = "Asia/Ho_Chi_Minh";
  private static final ChatRequest REQUEST =
      new ChatRequest(
          List.of(
              new ChatMessage(ChatRole.USER, "Xin chào"),
              new ChatMessage(ChatRole.ASSISTANT, "Chào bạn"),
              new ChatMessage(ChatRole.USER, "Tôi đau đầu gối")));

  @Test
  void chat_shouldAnswerWithTheModelReply_andNoSlotsYet() {
    var reply = service(FakeModels.answering("Bạn nên đi khám")).chat(USER_ID, ADDRESS, REQUEST);

    assertThat(reply.reply()).isEqualTo("Bạn nên đi khám");
    assertThat(reply.slots()).isEmpty();
  }

  @Test
  void chat_shouldSendTheRules_thenTheConversationInOrder() {
    var model = FakeModels.answering("ok");

    service(model).chat(USER_ID, ADDRESS, REQUEST);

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

    var reply = service(model).chat(USER_ID, ADDRESS, greeting);

    assertThat(reply.reply()).contains("Xin chào");
    assertThat(reply.slots()).isEmpty();
    assertThat(model.prompts).isEmpty();
  }

  @Test
  void chat_shouldStillAskTheModel_whenAGreetingCarriesAQuestion() {
    var model = FakeModels.answering("Bạn nên khám Cơ xương khớp");
    var request =
        new ChatRequest(List.of(new ChatMessage(ChatRole.USER, "Chào bạn, tôi đau đầu gối")));

    assertThat(service(model).chat(USER_ID, ADDRESS, request).reply())
        .isEqualTo("Bạn nên khám Cơ xương khớp");
    assertThat(model.prompts).hasSize(1);
  }

  @Test
  void chat_shouldTellTheModelWhatDayItIs() {
    var model = FakeModels.answering("ok");

    service(model).chat(USER_ID, ADDRESS, REQUEST);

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
            unlimited(),
            TIMEZONE);

    assertThat(service.chat(USER_ID, ADDRESS, REQUEST).reply()).isEqualTo("from ollama");
  }

  @Test
  void chat_shouldThrowUnavailable_whenNoProviderAnswers() {
    assertThatThrownBy(() -> service(FakeModels.failing()).chat(USER_ID, ADDRESS, REQUEST))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(AssistantErrorCode.ASSISTANT_UNAVAILABLE);
  }

  @Test
  void chat_shouldLogTheTokensOfEveryToolRound(CapturedOutput output) {
    var facilities = mock(FacilitySchedulingService.class);
    when(facilities.openClinics(any())).thenReturn(new PageImpl<>(List.of()));
    var service =
        new AssistantService(
            new ModelChain(
                List.of(AiProvider.create(ProviderCode.GROQ, usingOneTool())),
                List.of(ProviderCode.GROQ)),
            List.of(new ClinicTool(facilities, mock(SpecialtyService.class))),
            unlimited(),
            TIMEZONE);

    service.chat(USER_ID, ADDRESS, REQUEST);

    assertThat(output).contains("promptTokens=300 completionTokens=30");
    assertThat(output).doesNotContain("Tôi đau đầu gối");
  }

  @Test
  void chat_shouldNotAskTheModel_whenTheCallerIsOverTheLimit() {
    var model = FakeModels.answering("ok");
    var service =
        new AssistantService(
            new ModelChain(List.of(model.as(ProviderCode.GROQ)), List.of(ProviderCode.GROQ)),
            List.of(clinicTool()),
            new AssistantRateLimiter(Clock.systemUTC(), 1, 1, 500),
            TIMEZONE);
    service.chat(USER_ID, ADDRESS, REQUEST);

    assertThatThrownBy(() -> service.chat(USER_ID, ADDRESS, REQUEST))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(AssistantErrorCode.ASSISTANT_RATE_LIMITED);
    assertThat(model.prompts).hasSize(1);
  }

  private static AssistantRateLimiter unlimited() {
    return new AssistantRateLimiter(Clock.systemUTC(), 1000, 1000, 1000);
  }

  /** Asks for list_clinics first, then answers; each call reports its own token usage. */
  private static ChatModel usingOneTool() {
    return new ChatModel() {
      private int calls;

      @Override
      public ChatOptions getOptions() {
        return ToolCallingChatOptions.builder().build();
      }

      @Override
      public ChatResponse call(Prompt prompt) {
        calls++;
        var message =
            calls == 1
                ? AssistantMessage.builder()
                    .content("")
                    .toolCalls(List.of(new ToolCall("call-1", "function", "list_clinics", "{}")))
                    .build()
                : new AssistantMessage("ok");
        return new ChatResponse(
            List.of(new Generation(message)),
            ChatResponseMetadata.builder()
                .usage(new DefaultUsage(100 * calls, 10 * calls))
                .build());
      }
    };
  }

  private static AssistantService service(FakeModels model) {
    return new AssistantService(
        new ModelChain(List.of(model.as(ProviderCode.GROQ)), List.of(ProviderCode.GROQ)),
        List.of(clinicTool()),
        unlimited(),
        TIMEZONE);
  }

  private static ClinicTool clinicTool() {
    return new ClinicTool(mock(FacilitySchedulingService.class), mock(SpecialtyService.class));
  }
}

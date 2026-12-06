package com.se100.clinic.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import com.se100.clinic.assistant.AssistantDtos.ChatMessage;
import com.se100.clinic.assistant.AssistantDtos.ChatRole;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ShortTalkTest {
  @ParameterizedTest
  @ValueSource(
      strings = {"hi", "Hello", "  Hi ", "Xin chào!", "xin chao", "XIN CHÀO", "Chào bạn.", "alo?"})
  void replyTo_shouldGreetBack_whenTheMessageIsOnlyAGreeting(String text) {
    assertThat(ShortTalk.replyTo(user(text)))
        .hasValueSatisfying(r -> assertThat(r).contains("Xin chào"));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"cảm ơn", "Cảm ơn bạn!", "cam on", "Thanks", "thank you!!", "Thank you 🙏"})
  void replyTo_shouldAcknowledge_whenTheMessageIsOnlyThanks(String text) {
    assertThat(ShortTalk.replyTo(user(text)))
        .hasValueSatisfying(r -> assertThat(r).contains("Không có gì"));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "Chào bạn, tôi đau đầu",
        "thanks, cho mình hỏi gói khám",
        "thank you nhưng tôi cần đặt lịch",
        "hi bác sĩ nào khám tim",
        "xin chào xin chào xin chào xin chào xin chào",
        "gói khám tổng quát giá bao nhiêu"
      })
  void replyTo_shouldLeaveARealQuestionToTheModel(String text) {
    assertThat(ShortTalk.replyTo(user(text))).isEmpty();
  }

  @Test
  void replyTo_shouldLookOnlyAtTheLatestMessage() {
    var conversation =
        List.of(
            new ChatMessage(ChatRole.USER, "Tôi đau đầu gối"),
            new ChatMessage(ChatRole.ASSISTANT, "Bạn nên khám Cơ xương khớp"),
            new ChatMessage(ChatRole.USER, "cảm ơn"));

    assertThat(ShortTalk.replyTo(conversation)).isPresent();
  }

  @Test
  void replyTo_shouldIgnoreAnAssistantMessage() {
    var conversation = List.of(new ChatMessage(ChatRole.ASSISTANT, "xin chào"));

    assertThat(ShortTalk.replyTo(conversation)).isEmpty();
  }

  private static List<ChatMessage> user(String text) {
    return List.of(new ChatMessage(ChatRole.USER, text));
  }
}

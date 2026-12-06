package com.se100.clinic.assistant;

import com.se100.clinic.assistant.AssistantDtos.ChatMessage;
import com.se100.clinic.assistant.AssistantDtos.ChatRole;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Answers a bare greeting or thanks without asking the model.
 *
 * <p>Only a message that is nothing but such a phrase counts. Anything longer, such as "chào bạn,
 * tôi đau đầu", goes to the model, so a real question is never swallowed.
 */
final class ShortTalk {
  // The longest phrase below is far shorter; a longer message cannot be one of them.
  private static final int MAX_LENGTH = 40;

  // Compared after {@link #normalize}: no diacritics, lower case, no punctuation.
  private static final Set<String> GREETINGS =
      Set.of("hi", "hello", "hey", "alo", "chao", "xin chao", "chao ban");
  private static final Set<String> THANKS = Set.of("thanks", "thank you", "cam on", "cam on ban");

  private static final String GREETING_REPLY =
      "Xin chào! Mình có thể giúp bạn chọn chuyên khoa, xem gói khám và giá, hoặc tìm giờ khám"
          + " trống. Bạn cần gì?";
  private static final String THANKS_REPLY =
      "Không có gì! Cần hỏi thêm về chuyên khoa, gói khám hay giờ khám thì cứ nhắn mình nhé.";

  private ShortTalk() {}

  /** The canned reply when the latest message is only a greeting or thanks, else empty. */
  static Optional<String> replyTo(List<ChatMessage> messages) {
    ChatMessage last = messages.getLast();
    if (last.role() != ChatRole.USER || last.content().length() > MAX_LENGTH) {
      return Optional.empty();
    }
    String text = normalize(last.content());
    if (GREETINGS.contains(text)) {
      return Optional.of(GREETING_REPLY);
    }
    if (THANKS.contains(text)) {
      return Optional.of(THANKS_REPLY);
    }
    return Optional.empty();
  }

  /**
   * Lower case, diacritics and punctuation removed, spaces collapsed: "Xin chào!" is "xin chao".
   */
  static String normalize(String raw) {
    return Normalizer.normalize(raw, Normalizer.Form.NFD)
        .toLowerCase(Locale.ROOT)
        .replaceAll("\\p{M}", "")
        .replace('đ', 'd')
        .replaceAll("[^\\p{L}\\p{N}]+", " ")
        .trim();
  }
}

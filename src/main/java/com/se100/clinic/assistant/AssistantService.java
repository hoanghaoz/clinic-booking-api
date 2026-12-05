package com.se100.clinic.assistant;

import com.se100.clinic.assistant.AssistantDtos.ChatMessage;
import com.se100.clinic.assistant.AssistantDtos.ChatReply;
import com.se100.clinic.assistant.AssistantDtos.ChatRequest;
import java.util.List;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.stereotype.Service;

@Service
public class AssistantService {
  // The model has no tools yet, so it is told not to state anything about the clinic's data.
  private static final String RULES =
      """
      Bạn là trợ lý của hệ thống đặt lịch khám của một chuỗi phòng khám.
      - Trả lời bằng ngôn ngữ của người hỏi, ngắn gọn, chữ thường, không dùng bảng.
      - Không chẩn đoán bệnh, không kê thuốc. Chỉ gợi ý nên khám chuyên khoa nào.
      - Có dấu hiệu cấp cứu (đau ngực dữ dội, khó thở, ngất, chảy máu nhiều, yếu liệt đột ngột)
        thì bảo người dùng gọi 115 hoặc đến cấp cứu ngay.
      - Bạn chưa tra được dữ liệu của phòng khám: không nêu tên bác sĩ, giá, cơ sở, gói khám hay
        giờ trống. Hãy hướng dẫn người dùng xem ở màn hình đặt lịch.
      - Bạn không đặt, đổi hay huỷ lịch được.
      - Không hỏi số CCCD, số điện thoại hay thông tin định danh khác.
      """;

  private final ModelChain models;

  AssistantService(ModelChain models) {
    this.models = models;
  }

  public ChatReply chat(ChatRequest request) {
    List<Message> conversation =
        request.messages().stream().map(AssistantService::toModelMessage).toList();
    return new ChatReply(models.call(client -> answer(client, conversation)), List.of());
  }

  private static String answer(ChatClient client, List<Message> conversation) {
    String reply = client.prompt().system(RULES).messages(conversation).call().content();
    if (reply == null || reply.isBlank()) {
      throw new IllegalStateException("The model returned no text");
    }
    return reply;
  }

  private static Message toModelMessage(ChatMessage message) {
    return switch (message.role()) {
      case USER -> new UserMessage(message.content());
      case ASSISTANT -> new AssistantMessage(message.content());
    };
  }
}

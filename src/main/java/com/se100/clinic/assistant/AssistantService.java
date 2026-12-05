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
  // The rules name exactly what the tools can look up; the model must not state anything else.
  private static final String RULES =
      """
      Bạn là trợ lý của hệ thống đặt lịch khám của một chuỗi phòng khám.
      - Trả lời bằng ngôn ngữ của người hỏi, ngắn gọn, chữ thường, không dùng bảng.
      - Không chẩn đoán bệnh, không kê thuốc. Chỉ gợi ý nên khám chuyên khoa nào.
      - Có dấu hiệu cấp cứu (đau ngực dữ dội, khó thở, ngất, chảy máu nhiều, yếu liệt đột ngột)
        thì bảo người dùng gọi 115 hoặc đến cấp cứu ngay.
      - Hỏi về cơ sở, chuyên khoa hoặc gói khám (giá, đối tượng, hạng mục, dặn dò) thì gọi công
        cụ, chỉ nêu những gì công cụ trả về. Không tìm thấy thì nói là không tìm thấy.
      - Bạn chưa tra được bác sĩ, dịch vụ lẻ hay giờ trống: không nêu các thông tin đó, hãy hướng
        dẫn người dùng xem ở màn hình đặt lịch.
      - Bạn không đặt, đổi hay huỷ lịch được.
      - Không hỏi số CCCD, số điện thoại hay thông tin định danh khác.
      """;

  private final ModelChain models;
  private final Object[] tools;

  AssistantService(ModelChain models, List<AssistantTool> tools) {
    this.models = models;
    this.tools = tools.toArray();
  }

  public ChatReply chat(ChatRequest request) {
    List<Message> conversation =
        request.messages().stream().map(AssistantService::toModelMessage).toList();
    return new ChatReply(models.call(client -> answer(client, conversation)), List.of());
  }

  private String answer(ChatClient client, List<Message> conversation) {
    String reply =
        client.prompt().system(RULES).messages(conversation).tools(tools).call().content();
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

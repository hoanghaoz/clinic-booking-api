package com.se100.clinic.assistant;

import com.se100.clinic.appointment.BookingDtos.CreateRequest;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public final class AssistantDtos {
  private AssistantDtos() {}

  private static final int MAX_MESSAGES = 20;
  private static final int MAX_CONTENT_LENGTH = 2000;

  public enum ChatRole {
    USER,
    ASSISTANT
  }

  public record ChatMessage(
      @NotNull(message = "role là bắt buộc") ChatRole role,
      @NotBlank(message = "content không được để trống")
          @Size(max = MAX_CONTENT_LENGTH, message = "content không được vượt quá 2000 ký tự")
          String content) {}

  public record ChatRequest(
      @Schema(description = "Toàn bộ hội thoại, tin mới nhất ở cuối; server không lưu")
          @NotEmpty(message = "messages không được để trống")
          @Size(max = MAX_MESSAGES, message = "messages tối đa 20 tin")
          List<@NotNull(message = "tin nhắn không được null") @Valid ChatMessage> messages) {}

  /** A free slot the patient can tap; {@code booking} is the body of POST /api/v1/appointments. */
  public record Slot(
      String doctorName,
      String clinicName,
      Instant startAt,
      Instant endAt,
      BigDecimal price,
      CreateRequest booking) {}

  public record ChatReply(
      String reply,
      @Schema(description = "Giờ trống để bệnh nhân bấm chọn; rỗng khi không có gợi ý")
          List<Slot> slots) {}
}

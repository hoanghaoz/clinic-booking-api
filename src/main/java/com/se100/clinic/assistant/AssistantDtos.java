package com.se100.clinic.assistant;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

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

  /** A free slot with what the booking endpoint needs to take it. */
  public record Slot(
      UUID schedulePublicId,
      Long clinicId,
      String clinicName,
      Long doctorId,
      String doctorName,
      String specialtyName,
      Instant startAt,
      Instant endAt,
      UUID packagePublicId,
      String packageVersion,
      UUID servicePublicId,
      BigDecimal price) {}

  public record ChatReply(
      String reply,
      @Schema(description = "Giờ trống để bệnh nhân bấm chọn; rỗng khi không có gợi ý")
          List<Slot> slots) {}
}

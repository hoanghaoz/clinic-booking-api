package com.se100.clinic.assistant;

import com.se100.clinic.assistant.AssistantDtos.ChatReply;
import com.se100.clinic.assistant.AssistantDtos.ChatRequest;
import com.se100.clinic.shared.api.ApiDocs;
import com.se100.clinic.shared.api.ApiResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/assistant")
@PreAuthorize("hasRole('PATIENT')")
@Tag(name = "Trợ lý AI")
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
class AssistantController {
  private final AssistantService assistant;

  @PostMapping("/chat")
  @Operation(summary = "Hỏi trợ lý AI về gói khám, dịch vụ và giờ trống")
  @ApiResponse(responseCode = "200", description = "Thành công", useReturnTypeSchema = true)
  @ApiResponse(
      responseCode = "503",
      description = "ASSISTANT_NOT_CONFIGURED hoặc ASSISTANT_UNAVAILABLE",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  ResponseEntity<ApiResult<ChatReply>> chat(@Valid @RequestBody ChatRequest request) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(ApiResult.of(assistant.chat(request)));
  }
}

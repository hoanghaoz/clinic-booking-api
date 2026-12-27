package com.se100.clinic.assistant;

import com.se100.clinic.assistant.AssistantDtos.ChatReply;
import com.se100.clinic.assistant.AssistantDtos.ChatRequest;
import com.se100.clinic.auth.AuthDtos.AccountIdentity;
import com.se100.clinic.auth.AuthenticatedUserService;
import com.se100.clinic.shared.api.ApiDocs;
import com.se100.clinic.shared.api.ApiResult;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.CommonErrorCode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/assistant")
// Guests ask too; a signed-in caller must be a patient.
@PreAuthorize("isAnonymous() or hasRole('PATIENT')")
@Tag(name = "Trợ lý AI")
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
class AssistantController {
  private final AssistantService assistant;
  private final AuthenticatedUserService users;

  @PostMapping("/chat")
  @Operation(
      summary = "Hỏi trợ lý AI về gói khám, dịch vụ và giờ trống",
      description =
          "Khách không cần token. Gửi token thì phải là token còn hạn của bệnh nhân. Khách nhận giá"
              + " thường.")
  @ApiResponse(responseCode = "200", description = "Thành công", useReturnTypeSchema = true)
  @ApiResponse(
      responseCode = "429",
      description = "ASSISTANT_RATE_LIMITED",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  @ApiResponse(
      responseCode = "503",
      description = "ASSISTANT_NOT_CONFIGURED hoặc ASSISTANT_UNAVAILABLE",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  ResponseEntity<ApiResult<ChatReply>> chat(
      @AuthenticationPrincipal Jwt jwt,
      @Valid @RequestBody ChatRequest request,
      HttpServletRequest http) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(ApiResult.of(assistant.chat(userId(jwt), http.getRemoteAddr(), request)));
  }

  /** {@code null} for a guest. */
  private Long userId(Jwt jwt) {
    if (jwt == null) {
      return null;
    }
    return users
        .identityForSubject(jwt.getSubject())
        .map(AccountIdentity::userId)
        .orElseThrow(() -> new BusinessException(CommonErrorCode.AUTH_REQUIRED, "Cần đăng nhập"));
  }
}

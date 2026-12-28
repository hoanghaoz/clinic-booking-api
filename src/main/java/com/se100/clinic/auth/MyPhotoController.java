package com.se100.clinic.auth;

import com.se100.clinic.shared.api.ApiDocs;
import com.se100.clinic.shared.api.ApiResult;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.CommonErrorCode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * The signed-in account's own photo. The account always comes from the token, never the request.
 */
@RestController
@RequestMapping("/api/v1/auth/me/photo")
@Tag(name = "Ảnh đại diện", description = "Ảnh đại diện của tài khoản đang đăng nhập")
class MyPhotoController {

  private final AvatarService avatars;
  private final AuthenticatedUserService users;

  MyPhotoController(AvatarService avatars, AuthenticatedUserService users) {
    this.avatars = avatars;
    this.users = users;
  }

  @GetMapping
  @Operation(summary = "Xem ảnh đại diện của tôi", description = "`photoUrl` null nếu chưa có ảnh.")
  ApiResult<AuthDtos.PhotoResponse> get(Authentication authentication) {
    Long userId = userId(authentication);
    return ApiResult.of(new AuthDtos.PhotoResponse(avatars.urlOf(userId).orElse(null)));
  }

  @PutMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  @Operation(
      summary = "Đổi ảnh đại diện của tôi",
      description = "Field `file`: JPG, PNG hoặc WebP, tối đa 2 MB. Thay thế ảnh cũ.")
  @ApiResponse(
      responseCode = "400",
      description = "PHOTO_INVALID — không phải JPG, PNG, WebP",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  @ApiResponse(
      responseCode = "502",
      description = "PHOTO_UPLOAD_FAILED — dịch vụ lưu ảnh lỗi",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  @ApiResponse(
      responseCode = "503",
      description = "PHOTO_UPLOAD_UNAVAILABLE — server chưa cấu hình lưu ảnh",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  ApiResult<AuthDtos.PhotoResponse> upload(
      Authentication authentication, @RequestPart("file") MultipartFile file) throws IOException {
    Long userId = userId(authentication);
    return ApiResult.of(new AuthDtos.PhotoResponse(avatars.upload(userId, file.getBytes())));
  }

  private Long userId(Authentication authentication) {
    if (authentication == null) {
      throw authRequired();
    }
    return users
        .userIdForPrincipal(authentication.getName())
        .orElseThrow(MyPhotoController::authRequired);
  }

  private static BusinessException authRequired() {
    return new BusinessException(CommonErrorCode.AUTH_REQUIRED, "Cần đăng nhập");
  }
}

package com.se100.clinic.auth;

import com.se100.clinic.shared.api.ApiDocs;
import com.se100.clinic.shared.api.ApiResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.WebUtils;

@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Xác thực", description = "Đăng ký, đăng nhập, làm mới token và đăng xuất")
@ConditionalOnProperty(name = "app.security.jwt.enabled", havingValue = "true")
class AuthController {
  static final String DEFAULT_REFRESH_COOKIE_NAME = "refresh_token";
  static final String REFRESH_COOKIE_PATH = "/api/v1/auth";

  private final AuthService service;
  private final String refreshCookieName;
  private final boolean cookieSecure;
  private final String cookieSameSite;

  @Autowired
  AuthController(
      AuthService service,
      @Value("${app.security.jwt.refresh-cookie-name:" + DEFAULT_REFRESH_COOKIE_NAME + "}")
          String refreshCookieName,
      @Value("${app.security.jwt.cookie-secure:false}") boolean cookieSecure,
      @Value("${app.security.jwt.cookie-same-site:Lax}") String cookieSameSite) {
    this.service = service;
    this.refreshCookieName = refreshCookieName;
    this.cookieSecure = cookieSecure;
    this.cookieSameSite = cookieSameSite;
  }

  AuthController(AuthService service) {
    this(service, DEFAULT_REFRESH_COOKIE_NAME, false, "Lax");
  }

  @PostMapping("/register")
  @Operation(
      summary = "Đăng ký tài khoản (dành cho bệnh nhân và doanh nghiệp)",
      description =
          "Chưa tạo tài khoản: gửi mã 6 chữ số qua email và trả registrationToken để gửi tới"
              + " /verify-email. Thông tin đăng ký được giữ tạm 1 giờ."
              + " Bác sĩ và nhân viên y tế được Admin cấp tài khoản, không tự đăng ký qua endpoint này.")
  @ApiResponse(responseCode = "202", description = "Đã nhận đăng ký, chờ nhập mã")
  @ApiResponse(
      responseCode = "409",
      description = "EMAIL_EXISTS / USERNAME_EXISTS — email hoặc tên đăng nhập đã tồn tại",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  @ApiResponse(
      responseCode = "429",
      description = "OTP_COOLDOWN — email này vừa được gửi mã, đợi 60 giây",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  ResponseEntity<ApiResult<AuthDtos.RegisterResponse>> register(
      @Valid @RequestBody AuthDtos.RegisterRequest request) {
    return ResponseEntity.accepted()
        .cacheControl(CacheControl.noStore())
        .body(ApiResult.of(service.register(request)));
  }

  @PostMapping("/login")
  @Operation(summary = "Đăng nhập cấp access token và refresh token (qua cookie httpOnly)")
  @ApiResponse(
      responseCode = "401",
      description = "INVALID_CREDENTIALS — thông tin đăng nhập không hợp lệ",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  @ApiResponse(
      responseCode = "403",
      description =
          "EMAIL_NOT_VERIFIED — mật khẩu đúng nhưng email chưa xác minh; xác minh bằng luồng"
              + " /forgot-password",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  ResponseEntity<ApiResult<AuthDtos.TokenResponse>> login(
      @Valid @RequestBody AuthDtos.LoginRequest request) {
    AuthDtos.IssuedSession session = service.login(request);
    return respondWithSession(session);
  }

  @PostMapping("/verify-email")
  @Operation(
      summary = "Xác minh email bằng mã 6 chữ số và tạo tài khoản",
      description =
          "Mã gửi qua email khi đăng ký, có hiệu lực 10 phút và chỉ dùng một lần."
              + " Nhập sai 5 lần thì mã bị hủy, cần gửi lại mã.")
  @ApiResponse(responseCode = "204", description = "Đã tạo tài khoản, KHÔNG có body")
  @ApiResponse(
      responseCode = "409",
      description =
          "EMAIL_EXISTS / USERNAME_EXISTS — bị người khác lấy trong lúc chờ nhập mã, đăng ký lại",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  @ApiResponse(
      responseCode = "400",
      description = "INVALID_OTP — mã sai, hết hạn hoặc đã dùng; hoặc dữ liệu gửi lên không hợp lệ",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  ResponseEntity<Void> verifyEmail(@Valid @RequestBody AuthDtos.VerifyEmailRequest request) {
    service.verifyEmail(request);
    return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
  }

  @PostMapping("/resend-verification")
  @Operation(
      summary = "Gửi lại mã xác minh email",
      description =
          "Luôn trả 204 dù registrationToken còn hiệu lực hay không. Mỗi email chỉ được gửi 1 lần"
              + " mỗi 60 giây; yêu cầu trong thời gian chờ bị bỏ qua. FE tự đếm ngược 60 giây.")
  @ApiResponse(responseCode = "204", description = "Đã nhận yêu cầu, KHÔNG có body")
  ResponseEntity<Void> resendVerification(
      @Valid @RequestBody AuthDtos.ResendVerificationRequest request) {
    service.resendVerification(request);
    return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
  }

  @PostMapping("/forgot-password")
  @Operation(
      summary = "Quên mật khẩu: gửi mã đặt lại mật khẩu qua email",
      description =
          "Luôn trả 204 dù email có tồn tại hay không. Mỗi tài khoản chỉ được gửi 1 lần mỗi 60 giây;"
              + " yêu cầu trong thời gian chờ bị bỏ qua. FE tự đếm ngược 60 giây.")
  @ApiResponse(responseCode = "204", description = "Đã nhận yêu cầu, KHÔNG có body")
  ResponseEntity<Void> forgotPassword(@Valid @RequestBody AuthDtos.ForgotPasswordRequest request) {
    service.forgotPassword(request);
    return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
  }

  @PostMapping("/verify-reset-code")
  @Operation(
      summary = "Kiểm tra mã đặt lại mật khẩu mà chưa đổi mật khẩu",
      description =
          "Mã đúng thì vẫn còn dùng được cho /reset-password và không được gia hạn. Nhập sai được"
              + " tính chung với /reset-password: sai tổng cộng 5 lần thì mã bị hủy.")
  @ApiResponse(responseCode = "204", description = "Mã đúng, KHÔNG có body")
  @ApiResponse(
      responseCode = "400",
      description =
          "INVALID_OTP — mã sai, hết hạn, đã dùng hoặc email không tồn tại (không phân biệt);"
              + " hoặc VALIDATION_ERROR — dữ liệu gửi lên sai định dạng",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  ResponseEntity<Void> verifyResetCode(
      @Valid @RequestBody AuthDtos.VerifyResetCodeRequest request) {
    service.verifyResetCode(request);
    return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
  }

  @PostMapping("/reset-password")
  @Operation(
      summary = "Đặt lại mật khẩu bằng mã gửi qua email",
      description =
          "Mã có hiệu lực 10 phút, dùng một lần, nhập sai 5 lần thì bị hủy. Thành công thì mọi"
              + " phiên đăng nhập cũ bị thu hồi và email được tính là đã xác minh. Không tự đăng nhập:"
              + " FE chuyển người dùng về trang đăng nhập.")
  @ApiResponse(responseCode = "204", description = "Đã đổi mật khẩu, KHÔNG có body")
  @ApiResponse(
      responseCode = "400",
      description =
          "INVALID_OTP — mã sai, hết hạn hoặc đã dùng; hoặc VALIDATION_ERROR — mật khẩu mới không hợp lệ",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  ResponseEntity<Void> resetPassword(@Valid @RequestBody AuthDtos.ResetPasswordRequest request) {
    service.resetPassword(request);
    return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
  }

  @PostMapping("/refresh")
  @Operation(
      summary = "Làm mới access token và xoay vòng refresh token (rotation)",
      description =
          "Đọc refresh token từ cookie httpOnly, thu hồi token cũ và cấp cặp mới."
              + " Nếu token đã thu hồi bị dùng lại, toàn bộ session của user sẽ bị thu hồi.")
  @ApiResponse(
      responseCode = "401",
      description =
          "INVALID_REFRESH_TOKEN — refresh token thiếu, hết hạn, đã thu hồi hoặc không hợp lệ",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  ResponseEntity<ApiResult<AuthDtos.TokenResponse>> refresh(HttpServletRequest request) {
    AuthDtos.IssuedSession session = service.refresh(extractRefreshToken(request));
    return respondWithSession(session);
  }

  @PostMapping("/logout")
  @Operation(summary = "Đăng xuất, thu hồi refresh token hiện tại và xóa cookie")
  @ApiResponse(responseCode = "204", description = "Thành công, KHÔNG có body")
  ResponseEntity<Void> logout(HttpServletRequest request) {
    service.logout(extractRefreshToken(request));
    ResponseCookie cleared = buildRefreshCookie("", Duration.ZERO);
    return ResponseEntity.noContent()
        .cacheControl(CacheControl.noStore())
        .header("Pragma", "no-cache")
        .header(HttpHeaders.SET_COOKIE, cleared.toString())
        .build();
  }

  private ResponseEntity<ApiResult<AuthDtos.TokenResponse>> respondWithSession(
      AuthDtos.IssuedSession session) {
    ResponseCookie cookie =
        buildRefreshCookie(session.refreshToken(), Duration.ofSeconds(session.refreshExpiresIn()));
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .header("Pragma", "no-cache")
        .header(HttpHeaders.SET_COOKIE, cookie.toString())
        .body(ApiResult.of(session.tokenResponse()));
  }

  private ResponseCookie buildRefreshCookie(String value, Duration maxAge) {
    return ResponseCookie.from(refreshCookieName, value)
        .httpOnly(true)
        .secure(cookieSecure)
        .sameSite(cookieSameSite)
        .path(REFRESH_COOKIE_PATH)
        .maxAge(maxAge)
        .build();
  }

  private @Nullable String extractRefreshToken(HttpServletRequest request) {
    Cookie cookie = WebUtils.getCookie(request, refreshCookieName);
    return cookie == null ? null : cookie.getValue();
  }
}

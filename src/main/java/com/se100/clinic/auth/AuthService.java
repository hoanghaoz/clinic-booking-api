package com.se100.clinic.auth;

import com.se100.clinic.auth.enums.UserRole;
import com.se100.clinic.auth.enums.UserStatus;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.CommonErrorCode;
import com.se100.clinic.shared.error.ConflictException;
import com.se100.clinic.shared.error.DbErrors;
import com.se100.clinic.shared.error.FieldViolation;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnProperty(name = "app.security.jwt.enabled", havingValue = "true")
public class AuthService {
  static final long DEFAULT_REFRESH_LIFETIME_SECONDS = 7L * 24 * 3600;
  private static final long MIN_REFRESH_LIFETIME_SECONDS = 60L;
  private static final long MAX_REFRESH_LIFETIME_SECONDS = 30L * 24 * 3600;
  private static final int REFRESH_TOKEN_BYTES = 32;
  private static final int BCRYPT_MAX_BYTES = 72;

  private final UserRepository userRepository;
  private final RefreshTokenRepository refreshTokenRepository;
  private final JwtTokenService tokens;
  private final ApplicationEventPublisher events;
  private final OtpStore otpStore;
  private final PendingRegistrations pendingRegistrations;
  private final long refreshLifetimeSeconds;
  private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder();
  private final SecureRandom secureRandom = new SecureRandom();
  private final String dummyHash = passwords.encode("unused-account-timing-padding");

  @Autowired
  public AuthService(
      UserRepository userRepository,
      RefreshTokenRepository refreshTokenRepository,
      JwtTokenService tokens,
      ApplicationEventPublisher events,
      OtpStore otpStore,
      PendingRegistrations pendingRegistrations,
      @Value("${app.security.jwt.refresh-lifetime-seconds:604800}") long refreshLifetimeSeconds) {
    if (refreshLifetimeSeconds < MIN_REFRESH_LIFETIME_SECONDS
        || refreshLifetimeSeconds > MAX_REFRESH_LIFETIME_SECONDS) {
      throw new IllegalArgumentException(
          "Refresh token lifetime must be between 60 and 2592000 seconds (up to 30 days)");
    }
    this.userRepository = userRepository;
    this.refreshTokenRepository = refreshTokenRepository;
    this.tokens = tokens;
    this.events = events;
    this.otpStore = otpStore;
    this.pendingRegistrations = pendingRegistrations;
    this.refreshLifetimeSeconds = refreshLifetimeSeconds;
  }

  AuthService(
      UserRepository userRepository,
      RefreshTokenRepository refreshTokenRepository,
      JwtTokenService tokens,
      ApplicationEventPublisher events,
      OtpStore otpStore,
      PendingRegistrations pendingRegistrations) {
    this(
        userRepository,
        refreshTokenRepository,
        tokens,
        events,
        otpStore,
        pendingRegistrations,
        DEFAULT_REFRESH_LIFETIME_SECONDS);
  }

  /**
   * Holds the sign-up and mails a code; the account is created only by {@link #verifyEmail}. Not
   * transactional: nothing is written to the database.
   */
  public AuthDtos.RegisterResponse register(AuthDtos.RegisterRequest request) {
    List<FieldViolation> violations = new ArrayList<>();

    String normalizedEmail =
        request.email() == null ? "" : request.email().trim().toLowerCase(Locale.ROOT);
    if (normalizedEmail.isEmpty() || !isValidEmail(normalizedEmail)) {
      violations.add(new FieldViolation("email", "Email không đúng định dạng"));
    } else if (normalizedEmail.length() > 254) {
      violations.add(new FieldViolation("email", "Email tối đa 254 ký tự"));
    }

    String rawPassword = request.password();
    String passwordProblem = passwordProblem(rawPassword);
    if (passwordProblem != null) {
      violations.add(new FieldViolation("password", passwordProblem));
    }

    UserRole resolvedRole = request.role() == null ? UserRole.PATIENT : request.role();
    if (resolvedRole != UserRole.PATIENT && resolvedRole != UserRole.COMPANY) {
      violations.add(
          new FieldViolation(
              "role", "Chỉ bệnh nhân (PATIENT) và doanh nghiệp (COMPANY) được phép tự đăng ký"));
    }

    String resolvedUsername;
    if (request.username() != null) {
      resolvedUsername = request.username().trim();
      if (resolvedUsername.length() < 3 || resolvedUsername.length() > 100) {
        violations.add(new FieldViolation("username", "Tên đăng nhập phải từ 3 đến 100 ký tự"));
      }
    } else {
      resolvedUsername = normalizedEmail;
      if (resolvedUsername.length() > 100) {
        violations.add(
            new FieldViolation(
                "username",
                "Email dài hơn 100 ký tự, vui lòng nhập tên đăng nhập riêng tối đa 100 ký tự"));
      }
    }

    if (!violations.isEmpty()) {
      throw new BusinessException(
          CommonErrorCode.VALIDATION_ERROR, "Dữ liệu gửi lên không hợp lệ", violations);
    }

    requireUnused(normalizedEmail, resolvedUsername);
    if (!pendingRegistrations.tryAcquireCooldown(normalizedEmail)) {
      throw new BusinessException(
          AuthErrorCode.OTP_COOLDOWN, "Vui lòng đợi 60 giây trước khi yêu cầu mã mới");
    }

    PendingRegistrations.Pending signUp =
        pendingRegistrations.add(
            normalizedEmail, resolvedUsername, passwords.encode(rawPassword), resolvedRole);
    requestCode(signUp);
    return new AuthDtos.RegisterResponse(signUp.token(), signUp.email());
  }

  @Transactional
  public AuthDtos.IssuedSession login(AuthDtos.LoginRequest request) {
    if (request.password().getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
      passwords.matches("oversized-password-padding", dummyHash);
      throw invalidCredentials();
    }
    String identifier = request.username().trim();
    List<User> matches = userRepository.findByUsernameOrEmail(identifier);
    User user = matches.size() == 1 ? matches.getFirst() : null;
    boolean valid =
        passwords.matches(request.password(), user == null ? dummyHash : user.getPasswordHashed());
    if (!valid || user == null || user.getStatus() != UserStatus.ACTIVE) {
      throw invalidCredentials();
    }
    // Checked only after the password matched, so it says nothing about accounts to strangers.
    if (user.getEmailVerifiedAt() == null) {
      throw new BusinessException(
          AuthErrorCode.EMAIL_NOT_VERIFIED,
          "Email chưa được xác minh, hãy dùng Quên mật khẩu để xác minh");
    }
    return issueSession(user, Instant.now());
  }

  /**
   * Creates the account once the code from the mail is confirmed. A wrong, expired or used code and
   * an unknown token are one error.
   */
  @Transactional
  public void verifyEmail(AuthDtos.VerifyEmailRequest request) {
    PendingRegistrations.Pending signUp =
        pendingRegistrations.find(request.registrationToken()).orElseThrow(AuthService::invalidOtp);
    // True for one caller only, so the same sign-up cannot create two accounts.
    if (!otpStore.verifyAndConsume(
        signUp.otpSubjectId(), OtpPurpose.EMAIL_VERIFICATION, request.code())) {
      throw invalidOtp();
    }
    pendingRegistrations.remove(signUp.token());
    // The address or name may have been taken while the code was on its way.
    requireUnused(signUp.email(), signUp.username());

    User user = new User();
    user.setPublicId(UUID.randomUUID());
    user.setUsername(signUp.username());
    user.setEmail(signUp.email());
    user.setPasswordHashed(signUp.passwordHash());
    user.setRole(signUp.role());
    user.setStatus(UserStatus.ACTIVE);
    user.setEmailVerifiedAt(Instant.now());
    try {
      userRepository.saveAndFlush(user);
    } catch (DataIntegrityViolationException e) {
      if (!DbErrors.isUniqueViolation(e)) {
        throw e;
      }
      String constraint = DbErrors.constraintName(e);
      if (constraint != null
          && constraint.toLowerCase(Locale.ROOT).contains("username")
          && !signUp.username().equalsIgnoreCase(signUp.email())) {
        throw usernameExists(signUp.username());
      }
      throw emailExists(signUp.email());
    }
  }

  /**
   * Sends a new code for a pending sign-up. Always completes quietly: an unknown or expired token
   * and a request inside the cooldown look the same to the caller.
   */
  public void resendVerification(AuthDtos.ResendVerificationRequest request) {
    pendingRegistrations
        .find(request.registrationToken())
        .filter(signUp -> pendingRegistrations.tryAcquireCooldown(signUp.email()))
        .ifPresent(this::requestCode);
  }

  /** Sends a password reset code. Same quiet behaviour as {@link #resendVerification}. */
  public void forgotPassword(AuthDtos.ForgotPasswordRequest request) {
    User user = findActiveByEmail(request.email());
    if (user != null && otpStore.tryAcquireCooldown(user.getId(), OtpPurpose.PASSWORD_RESET)) {
      requestCode(user, OtpPurpose.PASSWORD_RESET);
    }
  }

  /**
   * Tells whether a password reset code is right, without using it up or changing the account. The
   * code is checked again by {@link #resetPassword}. Every failure, unknown email included, is the
   * same error.
   */
  public void verifyResetCode(AuthDtos.VerifyResetCodeRequest request) {
    User user = findActiveByEmail(request.email());
    if (user == null || !otpStore.verify(user.getId(), OtpPurpose.PASSWORD_RESET, request.code())) {
      throw invalidOtp();
    }
  }

  /**
   * Sets a new password after the emailed code is confirmed and ends every session of the account.
   * Proving the code also proves the user reads this mailbox, so an unverified email becomes
   * verified. The user is not logged in; they sign in with the new password.
   */
  @Transactional
  public void resetPassword(AuthDtos.ResetPasswordRequest request) {
    // Checked before the code is used, so a too weak password does not burn a valid code.
    String passwordProblem = passwordProblem(request.newPassword());
    if (passwordProblem != null) {
      throw new BusinessException(
          CommonErrorCode.VALIDATION_ERROR,
          "Dữ liệu gửi lên không hợp lệ",
          List.of(new FieldViolation("newPassword", passwordProblem)));
    }
    User user = findActiveByEmail(request.email());
    if (user == null
        || !otpStore.verifyAndConsume(user.getId(), OtpPurpose.PASSWORD_RESET, request.code())) {
      throw invalidOtp();
    }
    Instant now = Instant.now();
    user.setPasswordHashed(passwords.encode(request.newPassword()));
    if (user.getEmailVerifiedAt() == null) {
      user.setEmailVerifiedAt(now);
    }
    userRepository.save(user);
    refreshTokenRepository.revokeAllActiveByUserId(user.getId(), now);
  }

  /** What is wrong with a new password, in Vietnamese for the user, or null when it is fine. */
  private static String passwordProblem(String rawPassword) {
    if (rawPassword == null || rawPassword.isBlank()) {
      return "Mật khẩu không được để trống";
    }
    if (rawPassword.length() < 8 || rawPassword.length() > BCRYPT_MAX_BYTES) {
      return "Mật khẩu phải từ 8 đến 72 ký tự";
    }
    if (rawPassword.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
      return "Mật khẩu không được vượt quá 72 byte UTF-8";
    }
    return null;
  }

  private void requestCode(PendingRegistrations.Pending signUp) {
    events.publishEvent(
        new OtpRequested(signUp.otpSubjectId(), signUp.email(), OtpPurpose.EMAIL_VERIFICATION));
  }

  private void requireUnused(String email, String username) {
    if (userRepository.existsByEmailIgnoreCase(email)) {
      throw emailExists(email);
    }
    if (userRepository.existsByUsernameIgnoreCase(username)) {
      if (username.equalsIgnoreCase(email)) {
        throw emailExists(email);
      }
      throw usernameExists(username);
    }
  }

  private void requestCode(User user, OtpPurpose purpose) {
    events.publishEvent(new OtpRequested(user.getId(), user.getEmail(), purpose));
  }

  /** The single ACTIVE account with this email, or null. */
  private User findActiveByEmail(String email) {
    if (email == null) {
      return null;
    }
    List<User> matches =
        userRepository.findAllByEmailIgnoreCase(email.trim().toLowerCase(Locale.ROOT));
    return matches.size() == 1 && matches.getFirst().getStatus() == UserStatus.ACTIVE
        ? matches.getFirst()
        : null;
  }

  /**
   * Verifies the refresh token, rotates it, and issues a new token pair. If a previously revoked
   * refresh token is presented again (token reuse), all active refresh tokens of that user are
   * revoked immediately and committed before returning 401.
   */
  @Transactional(noRollbackFor = BusinessException.class)
  public AuthDtos.IssuedSession refresh(String rawRefreshToken) {
    if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
      throw invalidRefreshToken();
    }
    String tokenHash = hashRefreshToken(rawRefreshToken.trim());
    RefreshToken stored =
        refreshTokenRepository
            .findByTokenHashForUpdate(tokenHash)
            .orElseThrow(AuthService::invalidRefreshToken);

    Instant now = Instant.now();
    User user = stored.getUser();

    if (stored.getRevokedAt() != null) {
      refreshTokenRepository.revokeAllActiveByUserId(user.getId(), now);
      throw invalidRefreshToken();
    }

    if (!stored.getExpiresAt().isAfter(now)) {
      throw invalidRefreshToken();
    }

    if (user.getStatus() != UserStatus.ACTIVE) {
      refreshTokenRepository.revokeAllActiveByUserId(user.getId(), now);
      throw invalidRefreshToken();
    }

    stored.setRevokedAt(now);
    return issueSession(user, now);
  }

  @Transactional
  public void logout(String rawRefreshToken) {
    if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
      return;
    }
    String tokenHash = hashRefreshToken(rawRefreshToken.trim());
    refreshTokenRepository
        .findByTokenHashForUpdate(tokenHash)
        .ifPresent(
            token -> {
              if (token.getRevokedAt() == null) {
                token.setRevokedAt(Instant.now());
              }
            });
  }

  private AuthDtos.IssuedSession issueSession(User user, Instant now) {
    AuthDtos.TokenResponse baseToken = tokens.issue(user.getPublicId().toString());
    AuthDtos.TokenResponse accessToken =
        new AuthDtos.TokenResponse(
            baseToken.accessToken(),
            baseToken.tokenType(),
            baseToken.expiresIn(),
            user.getUsername(),
            user.getEmail(),
            user.getRole());
    String rawRefreshToken = generateRawRefreshToken();

    RefreshToken entity = new RefreshToken();
    entity.setUser(user);
    entity.setTokenHash(hashRefreshToken(rawRefreshToken));
    entity.setExpiresAt(now.plusSeconds(refreshLifetimeSeconds));
    refreshTokenRepository.saveAndFlush(entity);

    return new AuthDtos.IssuedSession(accessToken, rawRefreshToken, refreshLifetimeSeconds);
  }

  private String generateRawRefreshToken() {
    byte[] bytes = new byte[REFRESH_TOKEN_BYTES];
    secureRandom.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  static String hashRefreshToken(String rawRefreshToken) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      byte[] hashed = digest.digest(rawRefreshToken.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(hashed);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is required", e);
    }
  }

  private static boolean isValidEmail(String email) {
    int at = email.indexOf('@');
    return at > 0 && at == email.lastIndexOf('@') && at < email.length() - 1;
  }

  private static ConflictException emailExists(String email) {
    return new ConflictException(AuthErrorCode.EMAIL_EXISTS, "Email đã được đăng ký: " + email);
  }

  private static ConflictException usernameExists(String username) {
    return new ConflictException(
        AuthErrorCode.USERNAME_EXISTS, "Tên đăng nhập đã tồn tại: " + username);
  }

  private static BusinessException invalidCredentials() {
    return new BusinessException(
        AuthErrorCode.INVALID_CREDENTIALS, "Thông tin đăng nhập không hợp lệ");
  }

  private static BusinessException invalidOtp() {
    return new BusinessException(AuthErrorCode.INVALID_OTP, "Mã không hợp lệ hoặc đã hết hạn");
  }

  private static BusinessException invalidRefreshToken() {
    return new BusinessException(
        AuthErrorCode.INVALID_REFRESH_TOKEN, "Refresh token không hợp lệ hoặc đã hết hạn");
  }
}

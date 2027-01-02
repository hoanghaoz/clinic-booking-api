package com.se100.clinic.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.se100.clinic.auth.enums.UserRole;
import com.se100.clinic.auth.enums.UserStatus;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.CommonErrorCode;
import com.se100.clinic.shared.error.ConflictException;
import com.se100.clinic.shared.error.FieldViolation;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {
  private static final String SECRET = "test-only-random-key-0123456789-abcdef";

  @Mock private UserRepository userRepository;
  @Mock private RefreshTokenRepository refreshTokenRepository;
  @Mock private ApplicationEventPublisher events;
  @Mock private OtpStore otpStore;

  private final AtomicLong nanos = new AtomicLong();
  private final PendingRegistrations pending =
      new PendingRegistrations(Duration.ofHours(1), Duration.ofSeconds(60), nanos::get);

  private JwtTokenService jwtTokenService;
  private AuthService authService;

  @BeforeEach
  void setUp() {
    jwtTokenService = new JwtTokenService(SECRET, "clinic-booking-api", "clinic-booking-api", 900);
    authService =
        new AuthService(
            userRepository,
            refreshTokenRepository,
            jwtTokenService,
            events,
            otpStore,
            pending,
            604800);
  }

  private static AuthDtos.RegisterRequest signUp(String username, String email) {
    return new AuthDtos.RegisterRequest(username, email, "Password123!", UserRole.PATIENT);
  }

  private void advance(Duration time) {
    nanos.addAndGet(time.toNanos());
  }

  @Test
  void register_shouldKeepSignUpPending_andSaveNoAccount() {
    AuthDtos.RegisterResponse response =
        authService.register(signUp("  patient_01 ", "  Patient@Example.com "));

    assertThat(response.email()).isEqualTo("patient@example.com");
    PendingRegistrations.Pending kept = pending.find(response.registrationToken()).orElseThrow();
    assertThat(kept.username()).isEqualTo("patient_01");
    assertThat(kept.role()).isEqualTo(UserRole.PATIENT);
    assertThat(new BCryptPasswordEncoder().matches("Password123!", kept.passwordHash())).isTrue();
    verify(events)
        .publishEvent(
            new OtpRequested(
                kept.otpSubjectId(), "patient@example.com", OtpPurpose.EMAIL_VERIFICATION));
    verify(userRepository, never()).saveAndFlush(any());
  }

  @Test
  void register_companyWithNullUsername_defaultsUsernameToEmail() {
    AuthDtos.RegisterResponse response =
        authService.register(
            new AuthDtos.RegisterRequest(
                null, "HR@company.vn", "CompanyPass123", UserRole.COMPANY));

    PendingRegistrations.Pending kept = pending.find(response.registrationToken()).orElseThrow();
    assertThat(kept.username()).isEqualTo("hr@company.vn");
    assertThat(kept.role()).isEqualTo(UserRole.COMPANY);
  }

  @Test
  void register_shouldThrowOtpCooldown_whenSameAddressWasJustMailed() {
    authService.register(signUp("first", "same@example.com"));

    assertThatThrownBy(() -> authService.register(signUp("second", "same@example.com")))
        .isInstanceOfSatisfying(
            BusinessException.class,
            ex -> assertThat(ex.getErrorCode()).isEqualTo(AuthErrorCode.OTP_COOLDOWN));

    verify(events).publishEvent(any(OtpRequested.class));
  }

  @ParameterizedTest
  @EnumSource(
      value = UserRole.class,
      names = {"DOCTOR", "MEDICAL_STAFF", "ADMIN"})
  void register_disallowedRoles_throwsValidationError(UserRole disallowedRole) {
    assertThatThrownBy(
            () ->
                authService.register(
                    new AuthDtos.RegisterRequest(
                        "staff01", "staff01@example.com", "Password123!", disallowedRole)))
        .isInstanceOfSatisfying(
            BusinessException.class,
            ex -> {
              assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.VALIDATION_ERROR);
              assertThat(ex.getViolations())
                  .extracting(FieldViolation::field)
                  .containsExactly("role");
            });

    verify(userRepository, never()).saveAndFlush(any());
  }

  @Test
  void register_duplicateEmail_throws409EmailExists() {
    when(userRepository.existsByEmailIgnoreCase("dup@example.com")).thenReturn(true);

    assertThatThrownBy(
            () ->
                authService.register(
                    new AuthDtos.RegisterRequest(
                        "dupuser", "dup@example.com", "Password123!", UserRole.PATIENT)))
        .isInstanceOfSatisfying(
            ConflictException.class,
            ex -> assertThat(ex.getErrorCode()).isEqualTo(AuthErrorCode.EMAIL_EXISTS));

    verify(userRepository, never()).saveAndFlush(any());
  }

  @Test
  void login_validCredentials_issuesAccessTokenAndStoresHashedRefreshToken() {
    User user =
        activeUser(10L, "patient01", "patient01@example.com", "Password123!", UserRole.PATIENT);
    when(userRepository.findByUsernameOrEmail("patient01@example.com")).thenReturn(List.of(user));

    AuthDtos.IssuedSession session =
        authService.login(new AuthDtos.LoginRequest("patient01@example.com", "Password123!"));

    assertThat(session.tokenResponse().accessToken()).isNotBlank();
    assertThat(session.tokenResponse().tokenType()).isEqualTo("Bearer");
    assertThat(session.tokenResponse().expiresIn()).isEqualTo(900L);
    assertThat(session.refreshToken()).isNotBlank();
    assertThat(session.refreshExpiresIn()).isEqualTo(604800L);

    ArgumentCaptor<RefreshToken> savedToken = ArgumentCaptor.forClass(RefreshToken.class);
    verify(refreshTokenRepository).saveAndFlush(savedToken.capture());
    RefreshToken persisted = savedToken.getValue();
    assertThat(persisted.getUser()).isSameAs(user);
    assertThat(persisted.getTokenHash()).isNotEqualTo(session.refreshToken());
    assertThat(persisted.getTokenHash())
        .isEqualTo(AuthService.hashRefreshToken(session.refreshToken()));
    assertThat(persisted.getRevokedAt()).isNull();
    assertThat(persisted.getExpiresAt()).isAfter(Instant.now());
  }

  @Test
  void login_wrongPasswordOrUnknownOrDisabled_throws401GenericInvalidCredentials() {
    User user =
        activeUser(10L, "patient01", "patient01@example.com", "Password123!", UserRole.PATIENT);
    when(userRepository.findByUsernameOrEmail("patient01")).thenReturn(List.of(user));
    when(userRepository.findByUsernameOrEmail("unknown")).thenReturn(List.of());

    for (AuthDtos.LoginRequest badRequest :
        List.of(
            new AuthDtos.LoginRequest("patient01", "WrongPassword"),
            new AuthDtos.LoginRequest("unknown", "Password123!"),
            new AuthDtos.LoginRequest("patient01", "ậ".repeat(40)))) {
      assertThatThrownBy(() -> authService.login(badRequest))
          .isInstanceOfSatisfying(
              BusinessException.class,
              ex -> {
                assertThat(ex.getErrorCode()).isEqualTo(AuthErrorCode.INVALID_CREDENTIALS);
                assertThat(ex.getMessage()).isEqualTo("Thông tin đăng nhập không hợp lệ");
              });
    }

    user.setStatus(UserStatus.DISABLED);
    assertThatThrownBy(
            () -> authService.login(new AuthDtos.LoginRequest("patient01", "Password123!")))
        .isInstanceOfSatisfying(
            BusinessException.class,
            ex -> assertThat(ex.getErrorCode()).isEqualTo(AuthErrorCode.INVALID_CREDENTIALS));
  }

  @Test
  void refresh_validToken_rotatesOldTokenAndIssuesNewPair() {
    User user =
        activeUser(15L, "patient01", "patient01@example.com", "Password123!", UserRole.PATIENT);
    String rawOldToken = "old-raw-refresh-token";
    RefreshToken stored = new RefreshToken();
    stored.setUser(user);
    stored.setTokenHash(AuthService.hashRefreshToken(rawOldToken));
    stored.setExpiresAt(Instant.now().plusSeconds(3600));

    when(refreshTokenRepository.findByTokenHashForUpdate(stored.getTokenHash()))
        .thenReturn(Optional.of(stored));

    AuthDtos.IssuedSession newSession = authService.refresh(rawOldToken);

    assertThat(stored.getRevokedAt()).isNotNull();
    assertThat(newSession.refreshToken()).isNotBlank().isNotEqualTo(rawOldToken);
    assertThat(newSession.tokenResponse().accessToken()).isNotBlank();
    verify(refreshTokenRepository).saveAndFlush(any(RefreshToken.class));
  }

  @Test
  void refresh_whenRevokedTokenIsReused_revokesAllActiveUserSessionsAndThrows401() {
    User user =
        activeUser(22L, "patient01", "patient01@example.com", "Password123!", UserRole.PATIENT);
    String reusedRawToken = "already-rotated-token";
    RefreshToken revokedToken = new RefreshToken();
    revokedToken.setUser(user);
    revokedToken.setTokenHash(AuthService.hashRefreshToken(reusedRawToken));
    revokedToken.setExpiresAt(Instant.now().plusSeconds(3600));
    revokedToken.setRevokedAt(Instant.now().minusSeconds(60));

    when(refreshTokenRepository.findByTokenHashForUpdate(revokedToken.getTokenHash()))
        .thenReturn(Optional.of(revokedToken));

    assertThatThrownBy(() -> authService.refresh(reusedRawToken))
        .isInstanceOfSatisfying(
            BusinessException.class,
            ex -> assertThat(ex.getErrorCode()).isEqualTo(AuthErrorCode.INVALID_REFRESH_TOKEN));

    verify(refreshTokenRepository).revokeAllActiveByUserId(eq(22L), any(Instant.class));
    verify(refreshTokenRepository, never()).saveAndFlush(any());
  }

  @Test
  void logout_revokesActiveToken_andIgnoresMissingToken() {
    User user =
        activeUser(15L, "patient01", "patient01@example.com", "Password123!", UserRole.PATIENT);
    String rawToken = "active-refresh-token";
    RefreshToken stored = new RefreshToken();
    stored.setUser(user);
    stored.setTokenHash(AuthService.hashRefreshToken(rawToken));
    stored.setExpiresAt(Instant.now().plusSeconds(3600));

    when(refreshTokenRepository.findByTokenHashForUpdate(stored.getTokenHash()))
        .thenReturn(Optional.of(stored));

    authService.logout(rawToken);
    assertThat(stored.getRevokedAt()).isNotNull();

    authService.logout(null);
    authService.logout("   ");
  }

  private static User activeUser(
      Long id, String username, String email, String rawPassword, UserRole role) {
    User user = new User();
    user.setId(id);
    user.setPublicId(UUID.randomUUID());
    user.setUsername(username);
    user.setEmail(email);
    user.setPasswordHashed(new BCryptPasswordEncoder().encode(rawPassword));
    user.setRole(role);
    user.setStatus(UserStatus.ACTIVE);
    user.setEmailVerifiedAt(Instant.parse("2026-01-01T00:00:00Z"));
    return user;
  }

  private static User unverifiedUser(Long id, String email) {
    User user = activeUser(id, "patient01", email, "Password123!", UserRole.PATIENT);
    user.setEmailVerifiedAt(null);
    return user;
  }

  /** Stands in for the database: hands back the saved user with an id. */
  private static User saved(InvocationOnMock invocation) {
    User user = invocation.getArgument(0);
    user.setId(99L);
    return user;
  }

  @Test
  void login_shouldThrowEmailNotVerified_whenPasswordCorrectButEmailUnverified() {
    when(userRepository.findByUsernameOrEmail("patient01"))
        .thenReturn(List.of(unverifiedUser(10L, "patient01@example.com")));

    assertThatThrownBy(
            () -> authService.login(new AuthDtos.LoginRequest("patient01", "Password123!")))
        .isInstanceOfSatisfying(
            BusinessException.class,
            ex -> assertThat(ex.getErrorCode()).isEqualTo(AuthErrorCode.EMAIL_NOT_VERIFIED));

    verify(refreshTokenRepository, never()).saveAndFlush(any());
  }

  @Test
  void login_shouldThrowInvalidCredentials_whenPasswordWrongAndEmailUnverified() {
    when(userRepository.findByUsernameOrEmail("patient01"))
        .thenReturn(List.of(unverifiedUser(10L, "patient01@example.com")));

    assertThatThrownBy(
            () -> authService.login(new AuthDtos.LoginRequest("patient01", "WrongPassword")))
        .isInstanceOfSatisfying(
            BusinessException.class,
            ex -> assertThat(ex.getErrorCode()).isEqualTo(AuthErrorCode.INVALID_CREDENTIALS));
  }

  private AuthDtos.VerifyEmailRequest confirm(String token) {
    return new AuthDtos.VerifyEmailRequest(token, "123456");
  }

  private PendingRegistrations.Pending pendingSignUp(String username, String email) {
    String token = authService.register(signUp(username, email)).registrationToken();
    return pending.find(token).orElseThrow();
  }

  private void acceptCodeOf(PendingRegistrations.Pending signUp) {
    when(otpStore.verifyAndConsume(signUp.otpSubjectId(), OtpPurpose.EMAIL_VERIFICATION, "123456"))
        .thenReturn(true);
  }

  private void assertRejected(AuthDtos.VerifyEmailRequest request, AuthErrorCode code) {
    assertThatThrownBy(() -> authService.verifyEmail(request))
        .isInstanceOfSatisfying(
            BusinessException.class, ex -> assertThat(ex.getErrorCode()).isEqualTo(code));
  }

  @Test
  void verifyEmail_shouldCreateVerifiedAccount_whenCodeIsCorrect() {
    PendingRegistrations.Pending signUp = pendingSignUp("patient_01", "patient@example.com");
    acceptCodeOf(signUp);
    when(userRepository.saveAndFlush(any(User.class))).thenAnswer(AuthServiceTest::saved);

    authService.verifyEmail(confirm(signUp.token()));

    ArgumentCaptor<User> savedUser = ArgumentCaptor.forClass(User.class);
    verify(userRepository).saveAndFlush(savedUser.capture());
    User created = savedUser.getValue();
    assertThat(created.getUsername()).isEqualTo("patient_01");
    assertThat(created.getEmail()).isEqualTo("patient@example.com");
    assertThat(created.getRole()).isEqualTo(UserRole.PATIENT);
    assertThat(created.getStatus()).isEqualTo(UserStatus.ACTIVE);
    assertThat(created.getPasswordHashed()).isEqualTo(signUp.passwordHash());
    assertThat(created.getEmailVerifiedAt()).isNotNull();
    // The token is spent.
    assertThat(pending.find(signUp.token())).isEmpty();
  }

  @Test
  void verifyEmail_shouldSaveNothing_andKeepTheSignUp_whenCodeIsWrong() {
    PendingRegistrations.Pending signUp = pendingSignUp("patient_01", "patient@example.com");

    assertRejected(confirm(signUp.token()), AuthErrorCode.INVALID_OTP);

    verify(userRepository, never()).saveAndFlush(any());
    assertThat(pending.find(signUp.token())).isPresent();
  }

  @Test
  void verifyEmail_shouldThrowSameInvalidOtp_whenTokenIsUnknown() {
    assertRejected(confirm("no-such-token"), AuthErrorCode.INVALID_OTP);

    verifyNoInteractions(otpStore);
  }

  @Test
  void verifyEmail_shouldThrowEmailExists_whenAddressWasTakenWhileWaiting() {
    PendingRegistrations.Pending signUp = pendingSignUp("patient_01", "patient@example.com");
    acceptCodeOf(signUp);
    when(userRepository.existsByEmailIgnoreCase("patient@example.com")).thenReturn(true);

    assertRejected(confirm(signUp.token()), AuthErrorCode.EMAIL_EXISTS);

    verify(userRepository, never()).saveAndFlush(any());
  }

  @Test
  void verifyEmail_shouldThrowUsernameExists_whenNameWasTakenWhileWaiting() {
    PendingRegistrations.Pending signUp = pendingSignUp("patient_01", "patient@example.com");
    acceptCodeOf(signUp);
    when(userRepository.existsByUsernameIgnoreCase("patient_01")).thenReturn(true);

    assertRejected(confirm(signUp.token()), AuthErrorCode.USERNAME_EXISTS);
  }

  @Test
  void verifyEmail_shouldTranslateUniqueViolation_to409EmailExists() {
    PendingRegistrations.Pending signUp = pendingSignUp(null, "race@example.com");
    acceptCodeOf(signUp);
    SQLException sqlEx = new SQLException("duplicate key", "23505");
    ConstraintViolationException cve =
        new ConstraintViolationException("duplicate email", sqlEx, "users_email_key");
    when(userRepository.saveAndFlush(any(User.class)))
        .thenThrow(new DataIntegrityViolationException("duplicate", cve));

    assertRejected(confirm(signUp.token()), AuthErrorCode.EMAIL_EXISTS);
  }

  @Test
  void resendVerification_shouldPublishRequest_onceTheCooldownIsOver() {
    PendingRegistrations.Pending signUp = pendingSignUp("patient_01", "patient@example.com");
    advance(Duration.ofSeconds(61));

    authService.resendVerification(new AuthDtos.ResendVerificationRequest(signUp.token()));

    verify(events, times(2))
        .publishEvent(
            new OtpRequested(
                signUp.otpSubjectId(), "patient@example.com", OtpPurpose.EMAIL_VERIFICATION));
  }

  @Test
  void resendVerification_shouldDoNothing_insideCooldownOrForUnknownToken() {
    PendingRegistrations.Pending signUp = pendingSignUp("patient_01", "patient@example.com");

    authService.resendVerification(new AuthDtos.ResendVerificationRequest(signUp.token()));
    authService.resendVerification(new AuthDtos.ResendVerificationRequest("no-such-token"));

    // Only the mail from the registration itself.
    verify(events).publishEvent(any(OtpRequested.class));
  }

  @Test
  void forgotPassword_shouldPublishRequest_whenAccountExistsAndCooldownFree() {
    when(userRepository.findAllByEmailIgnoreCase("patient01@example.com"))
        .thenReturn(List.of(unverifiedUser(10L, "patient01@example.com")));
    when(otpStore.tryAcquireCooldown(10L, OtpPurpose.PASSWORD_RESET)).thenReturn(true);

    authService.forgotPassword(new AuthDtos.ForgotPasswordRequest("Patient01@example.com"));

    verify(events)
        .publishEvent(new OtpRequested(10L, "patient01@example.com", OtpPurpose.PASSWORD_RESET));
  }

  @Test
  void forgotPassword_shouldDoNothing_whenUnknownEmailDisabledAccountOrCooldownRunning() {
    User disabled = unverifiedUser(11L, "off@example.com");
    disabled.setStatus(UserStatus.DISABLED);
    User cooling = unverifiedUser(12L, "cool@example.com");
    when(userRepository.findAllByEmailIgnoreCase("nobody@example.com")).thenReturn(List.of());
    when(userRepository.findAllByEmailIgnoreCase("off@example.com")).thenReturn(List.of(disabled));
    when(userRepository.findAllByEmailIgnoreCase("cool@example.com")).thenReturn(List.of(cooling));
    when(otpStore.tryAcquireCooldown(12L, OtpPurpose.PASSWORD_RESET)).thenReturn(false);

    authService.forgotPassword(new AuthDtos.ForgotPasswordRequest("nobody@example.com"));
    authService.forgotPassword(new AuthDtos.ForgotPasswordRequest("off@example.com"));
    authService.forgotPassword(new AuthDtos.ForgotPasswordRequest("cool@example.com"));

    verifyNoInteractions(events);
  }

  @Test
  void verifyResetCode_shouldChangeNothing_whenCodeIsCorrect() {
    User user = unverifiedUser(10L, "patient01@example.com");
    when(userRepository.findAllByEmailIgnoreCase("patient01@example.com"))
        .thenReturn(List.of(user));
    when(otpStore.verify(10L, OtpPurpose.PASSWORD_RESET, "123456")).thenReturn(true);

    authService.verifyResetCode(
        new AuthDtos.VerifyResetCodeRequest("Patient01@example.com", "123456"));

    assertThat(user.getEmailVerifiedAt()).isNull();
    verify(otpStore, never()).verifyAndConsume(anyLong(), any(), any());
    verify(userRepository, never()).save(any());
    verifyNoInteractions(refreshTokenRepository);
  }

  @Test
  void verifyResetCode_shouldThrowInvalidOtp_whenCodeIsWrongOrEmailUnknown() {
    User user =
        activeUser(10L, "patient01", "patient01@example.com", "OldPassword1!", UserRole.PATIENT);
    when(userRepository.findAllByEmailIgnoreCase("patient01@example.com"))
        .thenReturn(List.of(user));
    when(userRepository.findAllByEmailIgnoreCase("nobody@example.com")).thenReturn(List.of());
    when(otpStore.verify(10L, OtpPurpose.PASSWORD_RESET, "000000")).thenReturn(false);

    for (String email : List.of("patient01@example.com", "nobody@example.com")) {
      assertThatThrownBy(
              () ->
                  authService.verifyResetCode(new AuthDtos.VerifyResetCodeRequest(email, "000000")))
          .isInstanceOfSatisfying(
              BusinessException.class,
              ex -> assertThat(ex.getErrorCode()).isEqualTo(AuthErrorCode.INVALID_OTP));
    }
  }

  @Test
  void resetPassword_shouldChangePassword_revokeSessionsAndVerifyEmail_whenCodeIsCorrect() {
    User user = unverifiedUser(10L, "patient01@example.com");
    when(userRepository.findAllByEmailIgnoreCase("patient01@example.com"))
        .thenReturn(List.of(user));
    when(otpStore.verifyAndConsume(10L, OtpPurpose.PASSWORD_RESET, "123456")).thenReturn(true);

    authService.resetPassword(
        new AuthDtos.ResetPasswordRequest("patient01@example.com", "123456", "BrandNew123!"));

    assertThat(new BCryptPasswordEncoder().matches("BrandNew123!", user.getPasswordHashed()))
        .isTrue();
    assertThat(user.getEmailVerifiedAt()).isNotNull();
    verify(userRepository).save(user);
    verify(refreshTokenRepository).revokeAllActiveByUserId(eq(10L), any(Instant.class));
  }

  @Test
  void resetPassword_shouldThrowInvalidOtp_andChangeNothing_whenCodeIsWrong() {
    User user =
        activeUser(10L, "patient01", "patient01@example.com", "OldPassword1!", UserRole.PATIENT);
    String oldHash = user.getPasswordHashed();
    when(userRepository.findAllByEmailIgnoreCase("patient01@example.com"))
        .thenReturn(List.of(user));
    when(otpStore.verifyAndConsume(10L, OtpPurpose.PASSWORD_RESET, "000000")).thenReturn(false);

    assertThatThrownBy(
            () ->
                authService.resetPassword(
                    new AuthDtos.ResetPasswordRequest(
                        "patient01@example.com", "000000", "BrandNew123!")))
        .isInstanceOfSatisfying(
            BusinessException.class,
            ex -> assertThat(ex.getErrorCode()).isEqualTo(AuthErrorCode.INVALID_OTP));

    assertThat(user.getPasswordHashed()).isEqualTo(oldHash);
    verify(userRepository, never()).save(any());
    verify(refreshTokenRepository, never()).revokeAllActiveByUserId(any(), any());
  }

  @Test
  void resetPassword_shouldThrowInvalidOtp_whenEmailUnknown() {
    when(userRepository.findAllByEmailIgnoreCase("nobody@example.com")).thenReturn(List.of());

    assertThatThrownBy(
            () ->
                authService.resetPassword(
                    new AuthDtos.ResetPasswordRequest(
                        "nobody@example.com", "123456", "BrandNew123!")))
        .isInstanceOfSatisfying(
            BusinessException.class,
            ex -> assertThat(ex.getErrorCode()).isEqualTo(AuthErrorCode.INVALID_OTP));

    verifyNoInteractions(otpStore);
  }

  @Test
  void resetPassword_shouldRejectWeakPassword_withoutUsingTheCode() {
    for (String weak : List.of("short", "ậ".repeat(40))) {
      assertThatThrownBy(
              () ->
                  authService.resetPassword(
                      new AuthDtos.ResetPasswordRequest("patient01@example.com", "123456", weak)))
          .isInstanceOfSatisfying(
              BusinessException.class,
              ex -> {
                assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.VALIDATION_ERROR);
                assertThat(ex.getViolations())
                    .extracting(FieldViolation::field)
                    .containsExactly("newPassword");
              });
    }

    verifyNoInteractions(otpStore);
    verifyNoInteractions(userRepository);
  }
}

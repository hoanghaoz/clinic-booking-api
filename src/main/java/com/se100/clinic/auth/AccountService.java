package com.se100.clinic.auth;

import com.se100.clinic.auth.AccountDtos.AccountView;
import com.se100.clinic.auth.AccountDtos.CreateAccountRequest;
import com.se100.clinic.auth.enums.UserRole;
import com.se100.clinic.auth.enums.UserStatus;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.ConflictException;
import com.se100.clinic.shared.error.DbErrors;
import com.se100.clinic.shared.error.NotFoundException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Accounts as an admin manages them. Each request looks its account up again, so a lock or a new
 * role applies from the account's next request.
 */
@Service
@ConditionalOnProperty(name = "app.security.jwt.enabled", havingValue = "true")
class AccountService {

  /** The roles an admin hands out. Patients and companies register themselves. */
  private static final Set<UserRole> STAFF_ROLES =
      Set.of(UserRole.ADMIN, UserRole.DOCTOR, UserRole.MEDICAL_STAFF);

  private final UserRepository users;
  private final RefreshTokenRepository refreshTokens;
  private final ApplicationEventPublisher events;
  private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder();
  private final SecureRandom random = new SecureRandom();

  AccountService(
      UserRepository users,
      RefreshTokenRepository refreshTokens,
      ApplicationEventPublisher events) {
    this.users = users;
    this.refreshTokens = refreshTokens;
    this.events = events;
  }

  @Transactional(readOnly = true)
  Page<AccountView> list(String keyword, UserRole role, UserStatus status, Pageable pageable) {
    return users.search(pattern(keyword), role, status, pageable).map(AccountView::from);
  }

  @Transactional(readOnly = true)
  AccountView view(UUID publicId) {
    return AccountView.from(find(publicId));
  }

  /**
   * Creates a staff account with a password nobody knows, and emails a code to set one. The admin
   * never learns the password; if the code expires, "forgot password" sends another.
   */
  @Transactional
  AccountView create(CreateAccountRequest request) {
    requireStaffRole(request.role());
    String email = request.email().trim().toLowerCase(Locale.ROOT);
    String username = request.username() == null ? email : request.username().trim();
    if (username.length() > 100) {
      throw new BusinessException(
          AuthErrorCode.ACCOUNT_ROLE_NOT_ALLOWED,
          "Email dài hơn 100 ký tự, hãy nhập tên đăng nhập riêng");
    }
    if (users.existsByEmailIgnoreCase(email)) {
      throw emailExists();
    }
    if (users.existsByUsernameIgnoreCase(username)) {
      throw usernameExists();
    }

    User user = new User();
    user.setEmail(email);
    user.setUsername(username);
    user.setRole(request.role());
    byte[] secret = new byte[32];
    random.nextBytes(secret);
    user.setPasswordHashed(passwords.encode(Base64.getEncoder().encodeToString(secret)));
    try {
      users.saveAndFlush(user);
    } catch (DataIntegrityViolationException e) {
      String constraint = DbErrors.isUniqueViolation(e) ? DbErrors.constraintName(e) : null;
      if (constraint == null) {
        throw e;
      }
      throw constraint.contains("username") ? usernameExists() : emailExists();
    }
    events.publishEvent(new OtpRequested(user.getId(), email, OtpPurpose.PASSWORD_RESET));
    return AccountView.from(user);
  }

  @Transactional
  AccountView changeStatus(UUID publicId, UserStatus status, String actorSubject) {
    User user = findForChange(publicId, actorSubject);
    user.setStatus(status);
    if (status == UserStatus.DISABLED) {
      refreshTokens.revokeAllActiveByUserId(user.getId(), Instant.now());
    }
    return AccountView.from(find(publicId));
  }

  @Transactional
  AccountView changeRole(UUID publicId, UserRole role, String actorSubject) {
    requireStaffRole(role);
    User user = findForChange(publicId, actorSubject);
    requireStaffRole(user.getRole());
    if (user.getRole() != role) {
      events.publishEvent(new AccountRoleChanging(user.getId(), user.getRole(), role));
      user.setRole(role);
      users.flush();
      refreshTokens.revokeAllActiveByUserId(user.getId(), Instant.now());
    }
    return AccountView.from(find(publicId));
  }

  /** The account to change, never the admin's own: that admin stays able to undo anything. */
  private User findForChange(UUID publicId, String actorSubject) {
    boolean stillAdmin =
        users.lockActiveAdmins().stream()
            .anyMatch(admin -> admin.getPublicId().toString().equals(actorSubject));
    if (!stillAdmin) {
      throw new ConflictException(
          AuthErrorCode.OWN_ACCOUNT_PROTECTED, "Tài khoản của bạn không còn là quản trị viên");
    }
    User user = find(publicId);
    if (user.getPublicId().toString().equals(actorSubject)) {
      throw new ConflictException(
          AuthErrorCode.OWN_ACCOUNT_PROTECTED, "Không thể tự khóa hoặc đổi vai trò của mình");
    }
    return user;
  }

  private User find(UUID publicId) {
    return users
        .findByPublicId(publicId)
        .orElseThrow(
            () ->
                new NotFoundException(AuthErrorCode.ACCOUNT_NOT_FOUND, "Không tìm thấy tài khoản"));
  }

  private static void requireStaffRole(UserRole role) {
    if (!STAFF_ROLES.contains(role)) {
      throw new BusinessException(
          AuthErrorCode.ACCOUNT_ROLE_NOT_ALLOWED,
          "Chỉ quản lý được vai trò ADMIN, DOCTOR và MEDICAL_STAFF");
    }
  }

  private static String pattern(String keyword) {
    if (keyword == null || keyword.isBlank()) {
      return "%";
    }
    String escaped =
        keyword
            .trim()
            .toLowerCase(Locale.ROOT)
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_");
    return "%" + escaped + "%";
  }

  private static ConflictException emailExists() {
    return new ConflictException(AuthErrorCode.EMAIL_EXISTS, "Email đã được đăng ký");
  }

  private static ConflictException usernameExists() {
    return new ConflictException(AuthErrorCode.USERNAME_EXISTS, "Tên đăng nhập đã tồn tại");
  }
}

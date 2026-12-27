package com.se100.clinic.auth;

import com.se100.clinic.auth.AuthDtos.ProvisionedAccount;
import com.se100.clinic.auth.enums.UserRole;
import com.se100.clinic.auth.enums.UserStatus;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.CommonErrorCode;
import com.se100.clinic.shared.error.ConflictException;
import com.se100.clinic.shared.error.DbErrors;
import com.se100.clinic.shared.error.FieldViolation;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * <b>PUBLIC</b> — accounts opened on someone's behalf. Nobody is told the password: it is random,
 * and the person sets their own through "forgot password", which also proves they read the mailbox.
 */
@Service
public class AccountProvisioningService {

  private final UserRepository users;
  private final ApplicationEventPublisher events;
  private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder();
  private final SecureRandom random = new SecureRandom();

  AccountProvisioningService(UserRepository users, ApplicationEventPublisher events) {
    this.users = users;
    this.events = events;
  }

  /**
   * The HR account for this email: the company account already using it, or a new one. An account
   * whose email was never verified gets a fresh random password, so whoever registered it without
   * owning the mailbox cannot use it once the owner verifies.
   */
  @Transactional
  public ProvisionedAccount companyAccount(String email) {
    String address = email.trim().toLowerCase(Locale.ROOT);
    List<User> matches = users.findAllByEmailIgnoreCase(address);
    if (matches.isEmpty()) {
      String username = address.length() > 100 ? address.substring(0, 100) : address;
      return view(create(address, username, UserRole.COMPANY), true);
    }
    User user = matches.getFirst();
    if (matches.size() > 1 || user.getRole() != UserRole.COMPANY) {
      throw emailExists();
    }
    if (user.getStatus() != UserStatus.ACTIVE) {
      throw new ConflictException(
          AuthErrorCode.EMAIL_EXISTS, "Tài khoản của email này đang bị khóa");
    }
    if (user.getEmailVerifiedAt() == null) {
      user.setPasswordHashed(randomPasswordHash());
      events.publishEvent(new AccountInvited(user.getEmail(), user.getUsername()));
    }
    return view(user, false);
  }

  /** The accounts with these internal ids, by username. */
  @Transactional(readOnly = true)
  public List<ProvisionedAccount> describe(Collection<Long> userIds) {
    return users.findAllById(userIds).stream()
        .map(user -> view(user, false))
        .sorted((a, b) -> a.username().compareToIgnoreCase(b.username()))
        .toList();
  }

  /** Creates an active account and emails the person how to set its password. */
  @Transactional
  User create(String email, String username, UserRole role) {
    String address = email.trim().toLowerCase(Locale.ROOT);
    String name = username == null ? address : username.trim();
    if (name.length() > 100) {
      throw new BusinessException(
          CommonErrorCode.VALIDATION_ERROR,
          "Dữ liệu không hợp lệ",
          List.of(
              new FieldViolation(
                  "username", "Email dài hơn 100 ký tự, hãy nhập tên đăng nhập riêng")));
    }
    if (users.existsByEmailIgnoreCase(address)) {
      throw emailExists();
    }
    if (users.existsByUsernameIgnoreCase(name)) {
      throw usernameExists();
    }
    User user = new User();
    user.setEmail(address);
    user.setUsername(name);
    user.setRole(role);
    user.setPasswordHashed(randomPasswordHash());
    try {
      users.saveAndFlush(user);
    } catch (DataIntegrityViolationException e) {
      String constraint = DbErrors.isUniqueViolation(e) ? DbErrors.constraintName(e) : null;
      if (constraint == null) {
        throw e;
      }
      throw constraint.contains("username") ? usernameExists() : emailExists();
    }
    events.publishEvent(new AccountInvited(address, name));
    return user;
  }

  private String randomPasswordHash() {
    byte[] secret = new byte[32];
    random.nextBytes(secret);
    return passwords.encode(Base64.getEncoder().encodeToString(secret));
  }

  private static ProvisionedAccount view(User user, boolean created) {
    return new ProvisionedAccount(
        user.getId(),
        user.getUsername(),
        user.getEmail(),
        user.getEmailVerifiedAt() != null,
        created);
  }

  private static ConflictException emailExists() {
    return new ConflictException(AuthErrorCode.EMAIL_EXISTS, "Email đã được đăng ký");
  }

  private static ConflictException usernameExists() {
    return new ConflictException(AuthErrorCode.USERNAME_EXISTS, "Tên đăng nhập đã tồn tại");
  }
}

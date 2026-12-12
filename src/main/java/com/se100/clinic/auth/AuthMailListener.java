package com.se100.clinic.auth;

import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Creates and emails the one-time code once the transaction that asked for it has committed. It
 * runs on another thread so a slow mail server never delays the HTTP response, and the code is
 * stored only in {@link OtpStore} (never in the database or the outbox).
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "app.security.jwt.enabled", havingValue = "true")
class AuthMailListener {
  private final OtpStore otpStore;
  private final JavaMailSender mailSender;
  private final String from;
  private final long ttlMinutes;

  AuthMailListener(
      OtpStore otpStore,
      JavaMailSender mailSender,
      @Value("${app.notification.mail-from:no-reply@clinic.local}") String from,
      @Value("${app.security.otp.ttl:10m}") Duration ttl) {
    this.otpStore = otpStore;
    this.mailSender = mailSender;
    this.from = from;
    this.ttlMinutes = Math.max(1, ttl.toMinutes());
  }

  /** No transaction is needed to publish this event (forgot password), hence the fallback. */
  @Async
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void send(OtpRequested event) {
    try {
      String code = otpStore.issue(event.userId(), event.purpose());
      SimpleMailMessage message = new SimpleMailMessage();
      message.setFrom(from);
      message.setTo(event.email());
      message.setSubject(subject(event.purpose()));
      message.setText(body(event.purpose(), code));
      mailSender.send(message);
    } catch (RuntimeException e) {
      // Only the user id and the error type: the address and the code must stay out of logs.
      log.warn(
          "Could not send {} code to user {}: {}",
          event.purpose(),
          event.userId(),
          e.getClass().getSimpleName());
    }
  }

  private static String subject(OtpPurpose purpose) {
    return switch (purpose) {
      case EMAIL_VERIFICATION -> "Mã xác minh email";
      case PASSWORD_RESET -> "Mã đặt lại mật khẩu";
    };
  }

  private String body(OtpPurpose purpose, String code) {
    String intro =
        switch (purpose) {
          case EMAIL_VERIFICATION -> "Mã xác minh email của bạn là: ";
          case PASSWORD_RESET -> "Mã đặt lại mật khẩu của bạn là: ";
        };
    return intro
        + code
        + "\n\nMã có hiệu lực trong "
        + ttlMinutes
        + " phút. Không chia sẻ mã này với bất kỳ ai."
        + "\nNếu bạn không yêu cầu, hãy bỏ qua email này.";
  }
}

package com.se100.clinic.auth;

import com.se100.clinic.shared.mail.Mail;
import com.se100.clinic.shared.mail.MailService;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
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
  private final MailService mailService;
  private final long ttlMinutes;
  private final String webUrl;

  AuthMailListener(
      OtpStore otpStore,
      MailService mailService,
      @Value("${app.security.otp.ttl:10m}") Duration ttl,
      @Value("${app.web.base-url}") String webUrl) {
    this.otpStore = otpStore;
    this.mailService = mailService;
    this.ttlMinutes = Math.max(1, ttl.toMinutes());
    this.webUrl = webUrl;
  }

  /** No transaction is needed to publish this event (forgot password), hence the fallback. */
  @Async
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void send(OtpRequested event) {
    try {
      String code = otpStore.issue(event.userId(), event.purpose());
      mailService.send(mail(event, code));
    } catch (RuntimeException e) {
      // Only the user id and the error type: the address and the code must stay out of logs.
      log.warn(
          "Could not send {} code to user {}: {}",
          event.purpose(),
          event.userId(),
          e.getClass().getSimpleName());
    }
  }

  /** No code is sent: it would have expired by the time most people read this. */
  @Async
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
  public void invite(AccountInvited event) {
    try {
      mailService.send(
          Mail.message(
              event.email(),
              "Tài khoản của bạn đã được tạo",
              "Tên đăng nhập: "
                  + event.username()
                  + "\n\nĐể đặt mật khẩu, mở "
                  + webUrl
                  + "/forgot-password (mục Quên mật khẩu), nhập email này rồi làm theo mã được gửi"
                  + " đến."));
    } catch (RuntimeException e) {
      // The address must stay out of logs.
      log.warn("Could not send an account invitation: {}", e.getClass().getSimpleName());
    }
  }

  /** The code also leads the subject, so it can be read from the inbox or a notification. */
  private Mail mail(OtpRequested event, String code) {
    Wording wording = wording(event.purpose());
    String note =
        "Mã có hiệu lực trong "
            + ttlMinutes
            + " phút. Không chia sẻ mã này với bất kỳ ai."
            + "\nNếu bạn không yêu cầu, hãy bỏ qua email này.";
    return Mail.code(
        event.email(),
        code + " là mã " + wording.codeName() + " của bạn",
        wording.heading(),
        wording.intro(),
        code,
        note);
  }

  private static Wording wording(OtpPurpose purpose) {
    return switch (purpose) {
      case EMAIL_VERIFICATION ->
          new Wording("xác minh email", "Xác minh email", "Dùng mã sau để xác minh email của bạn.");
      case PASSWORD_RESET ->
          new Wording("đặt lại mật khẩu", "Đặt lại mật khẩu", "Dùng mã sau để đặt lại mật khẩu.");
    };
  }

  private record Wording(String codeName, String heading, String intro) {}
}

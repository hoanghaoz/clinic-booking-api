package com.se100.clinic.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.se100.clinic.shared.mail.Mail;
import com.se100.clinic.shared.mail.MailService;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.MailSendException;

@ExtendWith(MockitoExtension.class)
class AuthMailListenerTest {
  @Mock private OtpStore otpStore;
  @Mock private MailService mailService;

  private AuthMailListener listener;

  @BeforeEach
  void setUp() {
    listener =
        new AuthMailListener(otpStore, mailService, Duration.ofMinutes(10), "https://web.test");
  }

  @Test
  void send_shouldPutTheIssuedCodeInSubjectAndCodeBox_whenVerifyingEmail() {
    when(otpStore.issue(5L, OtpPurpose.EMAIL_VERIFICATION)).thenReturn("123456");

    listener.send(new OtpRequested(5L, "patient@example.com", OtpPurpose.EMAIL_VERIFICATION));

    Mail mail = sentMail();
    assertThat(mail.to()).isEqualTo("patient@example.com");
    assertThat(mail.subject()).isEqualTo("123456 là mã xác minh email của bạn");
    assertThat(mail.heading()).isEqualTo("Xác minh email");
    assertThat(mail.code()).isEqualTo("123456");
    assertThat(mail.note()).contains("10 phút");
  }

  @Test
  void send_shouldUseResetWording_whenResettingPassword() {
    when(otpStore.issue(5L, OtpPurpose.PASSWORD_RESET)).thenReturn("654321");

    listener.send(new OtpRequested(5L, "patient@example.com", OtpPurpose.PASSWORD_RESET));

    Mail mail = sentMail();
    assertThat(mail.subject()).isEqualTo("654321 là mã đặt lại mật khẩu của bạn");
    assertThat(mail.heading()).isEqualTo("Đặt lại mật khẩu");
    assertThat(mail.code()).isEqualTo("654321");
  }

  @Test
  void send_shouldNotThrow_whenMailServerFails() {
    when(otpStore.issue(5L, OtpPurpose.PASSWORD_RESET)).thenReturn("654321");
    doThrow(new MailSendException("smtp down")).when(mailService).send(any(Mail.class));

    assertThatCode(
            () ->
                listener.send(
                    new OtpRequested(5L, "patient@example.com", OtpPurpose.PASSWORD_RESET)))
        .doesNotThrowAnyException();
  }

  private Mail sentMail() {
    ArgumentCaptor<Mail> sent = ArgumentCaptor.forClass(Mail.class);
    verify(mailService).send(sent.capture());
    return sent.getValue();
  }

  @Test
  void invite_shouldPointAtForgotPasswordAndCarryNoCode() {
    listener.invite(new AccountInvited("new@test.invalid", "newcomer"));

    var mail = ArgumentCaptor.forClass(Mail.class);
    verify(mailService).send(mail.capture());
    assertThat(mail.getValue().code()).isNull();
    assertThat(mail.getValue().body()).contains("newcomer", "https://web.test/forgot-password");
    verifyNoInteractions(otpStore);
  }
}

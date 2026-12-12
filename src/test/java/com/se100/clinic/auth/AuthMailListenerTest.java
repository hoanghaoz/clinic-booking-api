package com.se100.clinic.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

@ExtendWith(MockitoExtension.class)
class AuthMailListenerTest {
  @Mock private OtpStore otpStore;
  @Mock private JavaMailSender mailSender;

  private AuthMailListener listener;

  @BeforeEach
  void setUp() {
    listener =
        new AuthMailListener(otpStore, mailSender, "no-reply@clinic.test", Duration.ofMinutes(10));
  }

  @Test
  void send_shouldMailTheIssuedCode_whenVerifyingEmail() {
    when(otpStore.issue(5L, OtpPurpose.EMAIL_VERIFICATION)).thenReturn("123456");

    listener.send(new OtpRequested(5L, "patient@example.com", OtpPurpose.EMAIL_VERIFICATION));

    ArgumentCaptor<SimpleMailMessage> sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
    verify(mailSender).send(sent.capture());
    SimpleMailMessage message = sent.getValue();
    assertThat(message.getFrom()).isEqualTo("no-reply@clinic.test");
    assertThat(message.getTo()).containsExactly("patient@example.com");
    assertThat(message.getSubject()).isEqualTo("Mã xác minh email");
    assertThat(message.getText()).contains("123456").contains("10 phút");
  }

  @Test
  void send_shouldUseResetWording_whenResettingPassword() {
    when(otpStore.issue(5L, OtpPurpose.PASSWORD_RESET)).thenReturn("654321");

    listener.send(new OtpRequested(5L, "patient@example.com", OtpPurpose.PASSWORD_RESET));

    ArgumentCaptor<SimpleMailMessage> sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
    verify(mailSender).send(sent.capture());
    assertThat(sent.getValue().getSubject()).isEqualTo("Mã đặt lại mật khẩu");
    assertThat(sent.getValue().getText()).contains("654321");
  }

  @Test
  void send_shouldNotThrow_whenMailServerFails() {
    when(otpStore.issue(5L, OtpPurpose.PASSWORD_RESET)).thenReturn("654321");
    doThrow(new MailSendException("smtp down")).when(mailSender).send(any(SimpleMailMessage.class));

    assertThatCode(
            () ->
                listener.send(
                    new OtpRequested(5L, "patient@example.com", OtpPurpose.PASSWORD_RESET)))
        .doesNotThrowAnyException();
  }
}

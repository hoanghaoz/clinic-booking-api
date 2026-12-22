package com.se100.clinic.shared.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.io.IOException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.javamail.JavaMailSender;

@ExtendWith(MockitoExtension.class)
class MailServiceTest {
  @Mock private JavaMailSender mailSender;

  private MimeMessage sent;
  private MailService mailService;

  @BeforeEach
  void setUp() {
    sent = new MimeMessage((Session) null);
    when(mailSender.createMimeMessage()).thenReturn(sent);
    mailService = new MailService(mailSender, "no-reply@clinic.test");
  }

  @Test
  void send_shouldSetAddressesAndSubject() throws MessagingException {
    mailService.send(Mail.message("patient@example.com", "Xác nhận lịch khám", "Nội dung"));

    verify(mailSender).send(sent);
    assertThat(sent.getFrom()[0]).hasToString("no-reply@clinic.test");
    assertThat(sent.getRecipients(Message.RecipientType.TO)[0]).hasToString("patient@example.com");
    assertThat(sent.getSubject()).isEqualTo("Xác nhận lịch khám");
  }

  @Test
  void send_shouldCarryCodeInBothPlainTextAndHtml() throws Exception {
    mailService.send(
        Mail.code(
            "patient@example.com",
            "482913 là mã đặt lại mật khẩu",
            "Đặt lại mật khẩu",
            "Dùng mã sau để đặt lại mật khẩu.",
            "482913",
            "Mã có hiệu lực trong 10 phút."));

    assertThat(body("text/plain"))
        .contains("Dùng mã sau để đặt lại mật khẩu.", "482913", "Mã có hiệu lực trong 10 phút.");
    assertThat(body("text/html"))
        .contains("Đặt lại mật khẩu", "Mã có hiệu lực trong 10 phút.")
        .containsPattern("<div id=\"code\"[^>]*>482913</div>");
  }

  @Test
  void send_shouldEscapeMarkup_whenTextContainsHtml() throws Exception {
    mailService.send(
        Mail.message("patient@example.com", "Chào <b>", "Bác sĩ: <a href=\"x\">A & B</a>"));

    assertThat(body("text/html"))
        .contains("Chào &lt;b&gt;", "&lt;a href=&quot;x&quot;&gt;A &amp; B&lt;/a&gt;")
        .doesNotContain("<a href");
  }

  @Test
  void send_shouldKeepParagraphsAndLineBreaks() throws Exception {
    mailService.send(
        Mail.message("patient@example.com", "Lịch khám", "Dòng một\nDòng hai\n\nĐoạn mới"));

    assertThat(body("text/html"))
        .containsPattern("<p[^>]*>Dòng một<br>Dòng hai</p>")
        .containsPattern("<p[^>]*>Đoạn mới</p>");
  }

  @Test
  void send_shouldOmitCodeBox_whenThereIsNoCode() throws Exception {
    mailService.send(Mail.message("patient@example.com", "Lịch khám", "Nội dung"));

    assertThat(body("text/html")).doesNotContain("id=\"code\"");
  }

  private String body(String mimeType) throws MessagingException, IOException {
    sent.saveChanges();
    String found = find(sent, mimeType);
    assertThat(found).as("part %s", mimeType).isNotNull();
    return found.replace("\r\n", "\n");
  }

  private static String find(Part part, String mimeType) throws MessagingException, IOException {
    if (part.isMimeType(mimeType)) {
      return (String) part.getContent();
    }
    if (part.getContent() instanceof Multipart multipart) {
      for (int i = 0; i < multipart.getCount(); i++) {
        String found = find(multipart.getBodyPart(i), mimeType);
        if (found != null) {
          return found;
        }
      }
    }
    return null;
  }
}

package com.se100.clinic.shared.mail;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailPreparationException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

/**
 * Sends every outgoing email in the shared layout, as HTML with a plain text alternative. Failures
 * surface as {@link org.springframework.mail.MailException}; callers decide whether to retry.
 */
@Service
public class MailService {
  private final JavaMailSender mailSender;
  private final String from;

  MailService(
      JavaMailSender mailSender,
      @Value("${app.notification.mail-from:no-reply@clinic.local}") String from) {
    this.mailSender = mailSender;
    this.from = from;
  }

  public void send(Mail mail) {
    MimeMessage message = mailSender.createMimeMessage();
    try {
      MimeMessageHelper helper =
          new MimeMessageHelper(message, true, StandardCharsets.UTF_8.name());
      helper.setFrom(from);
      helper.setTo(mail.to());
      helper.setSubject(mail.subject());
      helper.setText(MailTemplate.plainText(mail), MailTemplate.html(mail));
    } catch (MessagingException e) {
      throw new MailPreparationException(e);
    }
    mailSender.send(message);
  }
}

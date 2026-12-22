package com.se100.clinic.shared.mail;

import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.web.util.HtmlUtils;

/**
 * Renders a {@link Mail}. Mail clients ignore scripts and most stylesheets, so the layout is a
 * table with inline styles.
 */
final class MailTemplate {
  private static final String LAYOUT =
      """
      <!DOCTYPE html>
      <html lang="vi">
      <body style="margin:0;padding:0;background:#f3f4f6;">
      <table role="presentation" width="100%%" cellpadding="0" cellspacing="0">
      <tr><td align="center" style="padding:24px 12px;">
      <table role="presentation" width="100%%" cellpadding="0" cellspacing="0"
        style="max-width:560px;background:#ffffff;border-radius:8px;font-family:Arial,sans-serif;\
        color:#1f2937;">
      <tr><td style="padding:16px 32px;background:#0f766e;border-radius:8px 8px 0 0;color:#ffffff;\
      font-size:18px;font-weight:bold;">Phòng khám</td></tr>
      <tr><td style="padding:24px 32px;font-size:15px;line-height:1.6;">
      <h1 style="margin:0 0 16px;font-size:20px;">%s</h1>
      %s
      </td></tr>
      <tr><td style="padding:0 32px 24px;font-size:12px;color:#6b7280;">\
      Email được gửi tự động, vui lòng không trả lời.</td></tr>
      </table>
      </td></tr>
      </table>
      </body>
      </html>
      """;

  // user-select:all lets one tap or click select the whole code in clients that honour it.
  private static final String CODE_BOX =
      """
      <div id="code" style="margin:20px 0;padding:16px;background:#f0fdfa;border:1px dashed #0f766e;\
      border-radius:8px;text-align:center;font-family:Consolas,monospace;font-size:32px;font-weight:bold;\
      letter-spacing:8px;-webkit-user-select:all;user-select:all;">%s</div>
      """;

  private MailTemplate() {}

  static String html(Mail mail) {
    StringBuilder content = new StringBuilder(paragraphs(mail.body()));
    if (mail.code() != null) {
      content.append(CODE_BOX.formatted(escape(mail.code())));
    }
    if (mail.note() != null) {
      content.append(paragraphs(mail.note()));
    }
    return LAYOUT.formatted(escape(mail.heading()), content);
  }

  static String plainText(Mail mail) {
    return Stream.of(mail.body(), mail.code(), mail.note())
        .filter(part -> part != null)
        .collect(Collectors.joining("\n\n"));
  }

  private static String paragraphs(String text) {
    return Stream.of(text.strip().split("\\R{2,}"))
        .map(
            paragraph ->
                "<p style=\"margin:0 0 12px;\">"
                    + escape(paragraph).replaceAll("\\R", "<br>")
                    + "</p>")
        .collect(Collectors.joining("\n"));
  }

  private static String escape(String value) {
    return HtmlUtils.htmlEscape(value, StandardCharsets.UTF_8.name());
  }
}

package com.se100.clinic.shared.mail;

/**
 * One email in the shared layout: a heading, the body, an optional one-time code in its own box and
 * an optional note under it. All values are plain text; {@link MailService} escapes them.
 *
 * <p>In {@code body} and {@code note} a blank line starts a new paragraph.
 */
public record Mail(
    String to, String subject, String heading, String body, String code, String note) {

  /** A plain notification: the subject is also the heading. */
  public static Mail message(String to, String subject, String body) {
    return new Mail(to, subject, subject, body, null, null);
  }

  /** An email that hands the reader a one-time code. */
  public static Mail code(
      String to, String subject, String heading, String body, String code, String note) {
    return new Mail(to, subject, heading, body, code, note);
  }
}

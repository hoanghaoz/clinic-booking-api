package com.se100.clinic.auth;

/** Keeps one-time email codes until they are used, expire or are guessed wrong too often. */
interface OtpStore {

  /** Creates a new 6-digit code for the user, replacing any earlier one, and returns it. */
  String issue(long userId, OtpPurpose purpose);

  /**
   * Checks the code without consuming it, so it can still be used once afterwards. A correct check
   * costs no attempt and does not extend the code's life. A wrong guess counts against the same
   * attempt limit as {@link #verifyAndConsume}.
   */
  boolean verify(long userId, OtpPurpose purpose, String code);

  /**
   * Checks the code and consumes it. Returns true for exactly one caller even when the same correct
   * code is submitted concurrently. A wrong guess counts against the attempt limit; once the limit
   * is reached the code is destroyed.
   */
  boolean verifyAndConsume(long userId, OtpPurpose purpose, String code);

  /**
   * Starts the resend cooldown for the user and purpose. Returns false while a previous cooldown is
   * still running, meaning no new code may be sent yet.
   */
  boolean tryAcquireCooldown(long userId, OtpPurpose purpose);
}

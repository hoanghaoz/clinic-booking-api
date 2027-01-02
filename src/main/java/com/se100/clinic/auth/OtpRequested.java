package com.se100.clinic.auth;

/**
 * Asks for a one-time code to be created and emailed. Published inside the use case; the code
 * itself is created and sent only after the surrounding transaction commits, so the event carries
 * no secret. For {@link OtpPurpose#EMAIL_VERIFICATION} no account exists yet, and {@code userId} is
 * the negative id of the pending sign-up.
 */
record OtpRequested(long userId, String email, OtpPurpose purpose) {}

package com.se100.clinic.auth;

/**
 * Asks for a one-time code to be created and emailed. Published inside the use case; the code
 * itself is created and sent only after the surrounding transaction commits, so the event carries
 * no secret.
 */
record OtpRequested(long userId, String email, OtpPurpose purpose) {}

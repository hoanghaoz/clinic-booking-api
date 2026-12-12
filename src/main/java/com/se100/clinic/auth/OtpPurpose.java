package com.se100.clinic.auth;

/** What a one-time email code is for. A code issued for one purpose never works for another. */
enum OtpPurpose {
  EMAIL_VERIFICATION,
  PASSWORD_RESET
}

package com.se100.clinic.auth;

/** Published when someone else opened an account for this person, who has yet to set a password. */
record AccountInvited(String email, String username) {}

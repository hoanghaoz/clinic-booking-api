package com.se100.clinic.auth;

import com.se100.clinic.auth.enums.UserRole;

/**
 * <b>PUBLIC</b> — published inside the transaction that changes an account's role. A module holding
 * a profile that only makes sense with the old role refuses the change by throwing.
 */
public record AccountRoleChanging(Long userId, UserRole from, UserRole to) {}

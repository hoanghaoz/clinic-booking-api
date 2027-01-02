package com.se100.clinic.auth;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import com.se100.clinic.auth.enums.UserRole;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Sign-ups that are waiting for their email code; no account exists yet. Each one is reached only
 * by its random token, so two people registering the same address never overwrite each other. Like
 * {@link CaffeineOtpStore}, state lives in this JVM only and is lost on restart.
 */
@Component
@ConditionalOnProperty(name = "app.security.jwt.enabled", havingValue = "true")
class PendingRegistrations {
  private static final int MAX_ENTRIES = 10_000;
  private static final int TOKEN_BYTES = 32;

  /**
   * @param otpSubjectId the key of this sign-up in {@link OtpStore}; negative, so it never collides
   *     with a user id
   */
  record Pending(
      String token,
      long otpSubjectId,
      String email,
      String username,
      String passwordHash,
      UserRole role) {}

  private final Cache<String, Pending> pending;
  private final Cache<String, Boolean> cooldowns;
  private final AtomicLong sequence = new AtomicLong();
  private final SecureRandom random = new SecureRandom();

  @Autowired
  PendingRegistrations(
      @Value("${app.security.otp.registration-ttl:1h}") Duration ttl,
      @Value("${app.security.otp.resend-cooldown:60s}") Duration resendCooldown) {
    this(ttl, resendCooldown, Ticker.systemTicker());
  }

  /** The ticker is injectable so tests can move time without sleeping. */
  PendingRegistrations(Duration ttl, Duration resendCooldown, Ticker ticker) {
    this.pending =
        Caffeine.newBuilder().ticker(ticker).maximumSize(MAX_ENTRIES).expireAfterWrite(ttl).build();
    this.cooldowns =
        Caffeine.newBuilder()
            .ticker(ticker)
            .maximumSize(MAX_ENTRIES)
            .expireAfterWrite(resendCooldown)
            .build();
  }

  Pending add(String email, String username, String passwordHash, UserRole role) {
    byte[] bytes = new byte[TOKEN_BYTES];
    random.nextBytes(bytes);
    String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    Pending added =
        new Pending(token, -sequence.incrementAndGet(), email, username, passwordHash, role);
    pending.put(token, added);
    return added;
  }

  Optional<Pending> find(String token) {
    return token == null ? Optional.empty() : Optional.ofNullable(pending.getIfPresent(token));
  }

  void remove(String token) {
    pending.invalidate(token);
  }

  /** False while a mail to this address is still recent, so the form cannot flood a mailbox. */
  boolean tryAcquireCooldown(String email) {
    return cooldowns.asMap().putIfAbsent(email, Boolean.TRUE) == null;
  }
}

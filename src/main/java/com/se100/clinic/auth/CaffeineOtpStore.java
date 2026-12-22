package com.se100.clinic.auth;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * In-memory {@link OtpStore}. State lives in this JVM only: it is lost on restart (the user just
 * asks for a new code) and is not shared between instances, so this is correct only while a single
 * application instance runs. Swap in a shared store before scaling out.
 */
@Component
@ConditionalOnProperty(name = "app.security.jwt.enabled", havingValue = "true")
class CaffeineOtpStore implements OtpStore {
  private static final int MIN_PEPPER_BYTES = 32;
  private static final int MAX_ENTRIES = 10_000;
  private static final int CODE_BOUND = 1_000_000;

  private final Cache<String, Entry> codes;
  private final Cache<String, Boolean> cooldowns;
  private final int maxAttempts;
  private final SecretKeySpec pepper;
  private final SecureRandom random = new SecureRandom();

  @Autowired
  CaffeineOtpStore(
      @Value("${app.security.otp.ttl:10m}") Duration ttl,
      @Value("${app.security.otp.max-attempts:5}") int maxAttempts,
      @Value("${app.security.otp.resend-cooldown:60s}") Duration resendCooldown,
      @Value("${app.security.otp.pepper:}") String pepper) {
    this(ttl, maxAttempts, resendCooldown, pepper, Ticker.systemTicker());
  }

  /** The ticker is injectable so tests can move time without sleeping. */
  CaffeineOtpStore(
      Duration ttl, int maxAttempts, Duration resendCooldown, String pepper, Ticker ticker) {
    byte[] pepperBytes = pepper.getBytes(StandardCharsets.UTF_8);
    if (pepperBytes.length < MIN_PEPPER_BYTES) {
      throw new IllegalArgumentException("OTP requires a pepper of at least 32 bytes");
    }
    if (ttl.isZero() || ttl.isNegative() || resendCooldown.isNegative() || maxAttempts < 1) {
      throw new IllegalArgumentException("OTP ttl, cooldown and max attempts are invalid");
    }
    this.maxAttempts = maxAttempts;
    this.pepper = new SecretKeySpec(pepperBytes, "HmacSHA256");
    this.codes =
        Caffeine.newBuilder().ticker(ticker).maximumSize(MAX_ENTRIES).expireAfterWrite(ttl).build();
    this.cooldowns =
        Caffeine.newBuilder()
            .ticker(ticker)
            .maximumSize(MAX_ENTRIES)
            .expireAfterWrite(resendCooldown)
            .build();
  }

  @Override
  public String issue(long userId, OtpPurpose purpose) {
    String code = String.format("%06d", random.nextInt(CODE_BOUND));
    codes.put(key(userId, purpose), new Entry(hash(userId, purpose, code)));
    return code;
  }

  @Override
  public boolean verify(long userId, OtpPurpose purpose, String code) {
    return check(userId, purpose, code, false);
  }

  @Override
  public boolean verifyAndConsume(long userId, OtpPurpose purpose, String code) {
    return check(userId, purpose, code, true);
  }

  private boolean check(long userId, OtpPurpose purpose, String code, boolean consume) {
    String key = key(userId, purpose);
    Entry entry = codes.getIfPresent(key);
    if (entry == null || code == null) {
      return false;
    }
    byte[] submitted = hash(userId, purpose, code);
    // One guess at a time per code, so parallel guesses cannot get past the limit and a correct
    // check never has to take an attempt, not even briefly.
    synchronized (entry) {
      // It may have been used, destroyed or replaced while this caller waited for the lock.
      if (codes.getIfPresent(key) != entry) {
        return false;
      }
      if (MessageDigest.isEqual(entry.hash, submitted)) {
        return !consume || codes.asMap().remove(key, entry);
      }
      entry.wrongGuesses++;
      if (entry.wrongGuesses >= maxAttempts) {
        codes.asMap().remove(key, entry);
      }
      return false;
    }
  }

  @Override
  public boolean tryAcquireCooldown(long userId, OtpPurpose purpose) {
    return cooldowns.asMap().putIfAbsent(key(userId, purpose), Boolean.TRUE) == null;
  }

  private static String key(long userId, OtpPurpose purpose) {
    return purpose + ":" + userId;
  }

  /** The user and purpose are part of the hash, so a stored value fits one code of one account. */
  private byte[] hash(long userId, OtpPurpose purpose, String code) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(pepper);
      return mac.doFinal(
          key(userId, purpose).concat(":").concat(code).getBytes(StandardCharsets.UTF_8));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("HmacSHA256 is not available", e);
    }
  }

  /**
   * The counter is changed in place. Replacing the entry after a wrong guess would count as a write
   * and restart the expiry, giving the code a longer life.
   */
  private static final class Entry {
    final byte[] hash;

    /** Guarded by this entry's monitor. */
    int wrongGuesses;

    Entry(byte[] hash) {
      this.hash = hash;
    }
  }
}

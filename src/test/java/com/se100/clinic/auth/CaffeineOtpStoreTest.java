package com.se100.clinic.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.benmanes.caffeine.cache.Ticker;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntPredicate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CaffeineOtpStoreTest {
  private static final String PEPPER = "test-only-otp-pepper-0123456789abcdef";
  private static final long USER = 7L;

  private final AtomicLong nanos = new AtomicLong();
  private final Ticker ticker = nanos::get;
  private CaffeineOtpStore store;

  @BeforeEach
  void setUp() {
    store = new CaffeineOtpStore(Duration.ofMinutes(10), 5, Duration.ofSeconds(60), PEPPER, ticker);
  }

  private void advance(Duration time) {
    nanos.addAndGet(time.toNanos());
  }

  private static String wrongCodeFor(String code) {
    return code.equals("000000") ? "000001" : "000000";
  }

  @Test
  void issue_shouldReturnSixDigitCode() {
    String code = store.issue(USER, OtpPurpose.EMAIL_VERIFICATION);

    assertThat(code).matches("\\d{6}");
  }

  @Test
  void verifyAndConsume_shouldSucceedOnlyOnce_whenCodeIsCorrect() {
    String code = store.issue(USER, OtpPurpose.EMAIL_VERIFICATION);

    assertThat(store.verifyAndConsume(USER, OtpPurpose.EMAIL_VERIFICATION, code)).isTrue();
    assertThat(store.verifyAndConsume(USER, OtpPurpose.EMAIL_VERIFICATION, code)).isFalse();
  }

  @Test
  void verifyAndConsume_shouldFail_whenNothingWasIssued() {
    assertThat(store.verifyAndConsume(USER, OtpPurpose.PASSWORD_RESET, "123456")).isFalse();
  }

  @Test
  void verifyAndConsume_shouldFail_whenCodeIsWrong() {
    String code = store.issue(USER, OtpPurpose.EMAIL_VERIFICATION);

    assertThat(store.verifyAndConsume(USER, OtpPurpose.EMAIL_VERIFICATION, wrongCodeFor(code)))
        .isFalse();
    assertThat(store.verifyAndConsume(USER, OtpPurpose.EMAIL_VERIFICATION, null)).isFalse();
  }

  @Test
  void verifyAndConsume_shouldFail_whenCodeBelongsToAnotherPurposeOrUser() {
    String code = store.issue(USER, OtpPurpose.EMAIL_VERIFICATION);

    assertThat(store.verifyAndConsume(USER, OtpPurpose.PASSWORD_RESET, code)).isFalse();
    assertThat(store.verifyAndConsume(USER + 1, OtpPurpose.EMAIL_VERIFICATION, code)).isFalse();
    // The real one is untouched by those misses.
    assertThat(store.verifyAndConsume(USER, OtpPurpose.EMAIL_VERIFICATION, code)).isTrue();
  }

  @Test
  void verifyAndConsume_shouldDestroyCode_afterMaxWrongAttempts() {
    String code = store.issue(USER, OtpPurpose.PASSWORD_RESET);
    String wrong = wrongCodeFor(code);

    for (int i = 0; i < 5; i++) {
      assertThat(store.verifyAndConsume(USER, OtpPurpose.PASSWORD_RESET, wrong)).isFalse();
    }

    assertThat(store.verifyAndConsume(USER, OtpPurpose.PASSWORD_RESET, code)).isFalse();
  }

  @Test
  void verifyAndConsume_shouldAcceptCode_whenWrongAttemptsStayBelowLimit() {
    String code = store.issue(USER, OtpPurpose.PASSWORD_RESET);
    String wrong = wrongCodeFor(code);

    for (int i = 0; i < 4; i++) {
      store.verifyAndConsume(USER, OtpPurpose.PASSWORD_RESET, wrong);
    }

    assertThat(store.verifyAndConsume(USER, OtpPurpose.PASSWORD_RESET, code)).isTrue();
  }

  @Test
  void verifyAndConsume_shouldFail_afterTtl() {
    String code = store.issue(USER, OtpPurpose.EMAIL_VERIFICATION);

    advance(Duration.ofMinutes(10).plusSeconds(1));

    assertThat(store.verifyAndConsume(USER, OtpPurpose.EMAIL_VERIFICATION, code)).isFalse();
  }

  @Test
  void verifyAndConsume_shouldNotExtendLifetime_whenGuessIsWrong() {
    String code = store.issue(USER, OtpPurpose.EMAIL_VERIFICATION);

    advance(Duration.ofMinutes(9));
    store.verifyAndConsume(USER, OtpPurpose.EMAIL_VERIFICATION, wrongCodeFor(code));
    advance(Duration.ofMinutes(2));

    assertThat(store.verifyAndConsume(USER, OtpPurpose.EMAIL_VERIFICATION, code)).isFalse();
  }

  @Test
  void issue_shouldReplaceEarlierCode() {
    String first = store.issue(USER, OtpPurpose.EMAIL_VERIFICATION);
    String second = store.issue(USER, OtpPurpose.EMAIL_VERIFICATION);

    if (!first.equals(second)) {
      assertThat(store.verifyAndConsume(USER, OtpPurpose.EMAIL_VERIFICATION, first)).isFalse();
    }
    assertThat(store.verifyAndConsume(USER, OtpPurpose.EMAIL_VERIFICATION, second)).isTrue();
  }

  @Test
  void verifyAndConsume_shouldSucceedForExactlyOneCaller_whenSubmittedConcurrently()
      throws Exception {
    String code = store.issue(USER, OtpPurpose.PASSWORD_RESET);

    // As many callers as the attempt limit, so none of them is cut off by the limit itself.
    assertThat(
            countSuccesses(5, i -> store.verifyAndConsume(USER, OtpPurpose.PASSWORD_RESET, code)))
        .isEqualTo(1);
  }

  @Test
  void verifyAndConsume_shouldDestroyCode_whenWrongGuessesArriveInParallel() throws Exception {
    String code = store.issue(USER, OtpPurpose.PASSWORD_RESET);
    String wrong = wrongCodeFor(code);

    int successes =
        countSuccesses(200, i -> store.verifyAndConsume(USER, OtpPurpose.PASSWORD_RESET, wrong));

    assertThat(successes).isZero();
    assertThat(store.verifyAndConsume(USER, OtpPurpose.PASSWORD_RESET, code)).isFalse();
  }

  private static int countSuccesses(int callers, IntPredicate call) throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(callers);
    CountDownLatch start = new CountDownLatch(1);
    try {
      List<Future<Boolean>> results = new ArrayList<>();
      for (int i = 0; i < callers; i++) {
        int caller = i;
        results.add(
            pool.submit(
                () -> {
                  start.await();
                  return call.test(caller);
                }));
      }
      start.countDown();
      int successes = 0;
      for (Future<Boolean> result : results) {
        if (result.get()) {
          successes++;
        }
      }
      return successes;
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void verify_shouldKeepCodeUsable_whenCodeIsCorrect() {
    String code = store.issue(USER, OtpPurpose.PASSWORD_RESET);

    // More checks than the attempt limit: a correct one must cost nothing.
    for (int i = 0; i < 10; i++) {
      assertThat(store.verify(USER, OtpPurpose.PASSWORD_RESET, code)).isTrue();
    }

    assertThat(store.verifyAndConsume(USER, OtpPurpose.PASSWORD_RESET, code)).isTrue();
    assertThat(store.verify(USER, OtpPurpose.PASSWORD_RESET, code)).isFalse();
  }

  @Test
  void verify_shouldNotUseUpLastAttempt_whenCodeIsCorrectAfterFourWrongGuesses() {
    String code = store.issue(USER, OtpPurpose.PASSWORD_RESET);
    String wrong = wrongCodeFor(code);
    for (int i = 0; i < 4; i++) {
      assertThat(store.verify(USER, OtpPurpose.PASSWORD_RESET, wrong)).isFalse();
    }

    assertThat(store.verify(USER, OtpPurpose.PASSWORD_RESET, code)).isTrue();
    assertThat(store.verifyAndConsume(USER, OtpPurpose.PASSWORD_RESET, code)).isTrue();
  }

  @Test
  void verify_shouldNotForgiveEarlierWrongGuesses_whenCodeIsCorrect() {
    String code = store.issue(USER, OtpPurpose.PASSWORD_RESET);
    String wrong = wrongCodeFor(code);
    for (int i = 0; i < 4; i++) {
      store.verify(USER, OtpPurpose.PASSWORD_RESET, wrong);
    }
    store.verify(USER, OtpPurpose.PASSWORD_RESET, code);

    store.verify(USER, OtpPurpose.PASSWORD_RESET, wrong);

    assertThat(store.verifyAndConsume(USER, OtpPurpose.PASSWORD_RESET, code)).isFalse();
  }

  @Test
  void verify_shouldShareAttemptLimitWithVerifyAndConsume() {
    String code = store.issue(USER, OtpPurpose.PASSWORD_RESET);
    String wrong = wrongCodeFor(code);

    for (int i = 0; i < 3; i++) {
      store.verify(USER, OtpPurpose.PASSWORD_RESET, wrong);
    }
    for (int i = 0; i < 2; i++) {
      store.verifyAndConsume(USER, OtpPurpose.PASSWORD_RESET, wrong);
    }

    assertThat(store.verify(USER, OtpPurpose.PASSWORD_RESET, code)).isFalse();
    assertThat(store.verifyAndConsume(USER, OtpPurpose.PASSWORD_RESET, code)).isFalse();
  }

  @Test
  void verify_shouldFail_whenCodeIsMissingOrBelongsToAnotherPurpose() {
    String code = store.issue(USER, OtpPurpose.EMAIL_VERIFICATION);

    assertThat(store.verify(USER, OtpPurpose.PASSWORD_RESET, code)).isFalse();
    assertThat(store.verify(USER, OtpPurpose.EMAIL_VERIFICATION, null)).isFalse();
  }

  @Test
  void verify_shouldNotExtendLifetime_whenCodeIsCorrect() {
    String code = store.issue(USER, OtpPurpose.PASSWORD_RESET);

    advance(Duration.ofMinutes(9));
    assertThat(store.verify(USER, OtpPurpose.PASSWORD_RESET, code)).isTrue();
    advance(Duration.ofMinutes(2));

    assertThat(store.verify(USER, OtpPurpose.PASSWORD_RESET, code)).isFalse();
    assertThat(store.verifyAndConsume(USER, OtpPurpose.PASSWORD_RESET, code)).isFalse();
  }

  @Test
  void verify_shouldAcceptEveryCorrectCheck_whenMixedWithWrongGuessesInParallel() throws Exception {
    String code = store.issue(USER, OtpPurpose.PASSWORD_RESET);
    String wrong = wrongCodeFor(code);

    // Four wrong guesses are below the limit, so no correct check may be refused because of them.
    int successes =
        countSuccesses(
            100, i -> store.verify(USER, OtpPurpose.PASSWORD_RESET, i % 25 == 0 ? wrong : code));

    assertThat(successes).isEqualTo(96);
    assertThat(store.verifyAndConsume(USER, OtpPurpose.PASSWORD_RESET, code)).isTrue();
  }

  @Test
  void verify_shouldDestroyCode_whenWrongGuessesArriveInParallel() throws Exception {
    String code = store.issue(USER, OtpPurpose.PASSWORD_RESET);
    String wrong = wrongCodeFor(code);

    int successes = countSuccesses(200, i -> store.verify(USER, OtpPurpose.PASSWORD_RESET, wrong));

    assertThat(successes).isZero();
    assertThat(store.verifyAndConsume(USER, OtpPurpose.PASSWORD_RESET, code)).isFalse();
  }

  @Test
  void tryAcquireCooldown_shouldBlockUntilCooldownEnds() {
    assertThat(store.tryAcquireCooldown(USER, OtpPurpose.PASSWORD_RESET)).isTrue();
    assertThat(store.tryAcquireCooldown(USER, OtpPurpose.PASSWORD_RESET)).isFalse();
    // Another purpose or user has its own cooldown.
    assertThat(store.tryAcquireCooldown(USER, OtpPurpose.EMAIL_VERIFICATION)).isTrue();
    assertThat(store.tryAcquireCooldown(USER + 1, OtpPurpose.PASSWORD_RESET)).isTrue();

    advance(Duration.ofSeconds(61));

    assertThat(store.tryAcquireCooldown(USER, OtpPurpose.PASSWORD_RESET)).isTrue();
  }

  @Test
  void constructor_shouldReject_whenPepperIsTooShort() {
    assertThatThrownBy(
            () ->
                new CaffeineOtpStore(
                    Duration.ofMinutes(10), 5, Duration.ofSeconds(60), "too-short", ticker))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void constructor_shouldReject_whenPepperIsMissing() {
    assertThatThrownBy(
            () ->
                new CaffeineOtpStore(Duration.ofMinutes(10), 5, Duration.ofSeconds(60), "", ticker))
        .isInstanceOf(IllegalArgumentException.class);
  }
}

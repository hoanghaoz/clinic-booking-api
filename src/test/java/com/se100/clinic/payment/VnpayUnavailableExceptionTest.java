package com.se100.clinic.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;

/** A request may be sent again only when it certainly never left. */
class VnpayUnavailableExceptionTest {

  @Test
  void neverReached_shouldBeTrue_whenTheConnectionWasNotMade() {
    assertThat(unavailable(new ExecutionException(new ConnectException("refused"))).neverReached())
        .isTrue();
    assertThat(
            unavailable(new ExecutionException(new HttpConnectTimeoutException("connect")))
                .neverReached())
        .isTrue();
    assertThat(
            unavailable(new ExecutionException(new UnknownHostException("no such host")))
                .neverReached())
        .isTrue();
  }

  @Test
  void neverReached_shouldBeFalse_whenTheRequestMayHaveBeenSent() {
    assertThat(unavailable(new TimeoutException()).neverReached()).isFalse();
    assertThat(unavailable(new ExecutionException(new IOException("reset"))).neverReached())
        .isFalse();
    assertThat(
            unavailable(new ExecutionException(new SocketTimeoutException("read"))).neverReached())
        .isFalse();
    assertThat(
            unavailable(new ExecutionException(new HttpTimeoutException("response")))
                .neverReached())
        .isFalse();
    assertThat(unavailable(new InterruptedException()).neverReached()).isFalse();
  }

  private static VnpayUnavailableException unavailable(Throwable cause) {
    return new VnpayUnavailableException(cause);
  }
}

package com.se100.clinic.payment;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SepaySignatureTest {

  private static final String TIMESTAMP = "1735200000";
  private static final byte[] BODY = "{\"id\":1}".getBytes(UTF_8);

  // printf '1735200000.{"id":1}' | openssl dgst -sha256 -hmac test-webhook-secret
  private static final String SIGNATURE =
      "sha256=8b9666c59093f5677be9c58f2374b7199ae25c4614e071eb49ca03f35b2c8339";

  private final SepaySignature signature =
      new SepaySignature(new SepayProperties("0123456789", "MBBank", "test-webhook-secret"));

  @Test
  void matches_shouldAcceptSePaysSignature() {
    assertThat(signature.matches(SIGNATURE, TIMESTAMP, BODY)).isTrue();
  }

  @Test
  void matches_shouldRefuse_whenBodyOrTimestampChanged() {
    assertThat(signature.matches(SIGNATURE, TIMESTAMP, "{\"id\":2}".getBytes(UTF_8))).isFalse();
    assertThat(signature.matches(SIGNATURE, "1735200001", BODY)).isFalse();
  }

  @Test
  void matches_shouldRefuse_whenAPartIsMissing() {
    assertThat(signature.matches(null, TIMESTAMP, BODY)).isFalse();
    assertThat(signature.matches(SIGNATURE, null, BODY)).isFalse();
    assertThat(signature.matches(SIGNATURE.substring("sha256=".length()), TIMESTAMP, BODY))
        .isFalse();
  }
}

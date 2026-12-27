package com.se100.clinic.payment;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** SePay signs {@code {timestamp}.{raw body}} with HMAC-SHA256 and the webhook's secret. */
@Component
@RequiredArgsConstructor
class SepaySignature {

  private static final String ALGORITHM = "HmacSHA256";

  private final SepayProperties sepay;

  /**
   * The age of the timestamp is not checked: SePay does not say whether a retry is signed again,
   * and a replayed notification changes nothing, because a payment is settled once.
   */
  boolean matches(String signatureHeader, String timestampHeader, byte[] body) {
    if (signatureHeader == null || timestampHeader == null) {
      return false;
    }
    try {
      Mac mac = Mac.getInstance(ALGORITHM);
      mac.init(new SecretKeySpec(sepay.webhookSecret().getBytes(UTF_8), ALGORITHM));
      mac.update((timestampHeader + ".").getBytes(UTF_8));
      String expected = "sha256=" + HexFormat.of().formatHex(mac.doFinal(body));
      return MessageDigest.isEqual(expected.getBytes(UTF_8), signatureHeader.getBytes(UTF_8));
    } catch (GeneralSecurityException error) {
      throw new IllegalStateException("Cannot compute the SePay signature", error);
    }
  }
}

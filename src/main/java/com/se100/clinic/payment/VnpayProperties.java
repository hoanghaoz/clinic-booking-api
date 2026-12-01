package com.se100.clinic.payment;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

/** VNPAY connection settings. The two credentials come from the environment and have no default. */
@ConfigurationProperties("app.payment.vnpay")
record VnpayProperties(
    String tmnCode,
    String hashSecret,
    String payUrl,
    String apiUrl,
    String returnUrl,
    String serverIp,
    Duration connectTimeout,
    Duration readTimeout) {

  boolean configured() {
    return StringUtils.hasText(tmnCode) && StringUtils.hasText(hashSecret);
  }

  /** The default record text would put the hash secret into any log that prints this object. */
  @Override
  public String toString() {
    return "VnpayProperties[tmnCode=%s, payUrl=%s, apiUrl=%s, returnUrl=%s, serverIp=%s]"
        .formatted(tmnCode, payUrl, apiUrl, returnUrl, serverIp);
  }
}

package com.se100.clinic.payment;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

/**
 * The bank account SePay watches and the secret its webhook is signed with. All three come from the
 * environment and have no default.
 */
@ConfigurationProperties("app.payment.sepay")
record SepayProperties(String accountNumber, String bank, String webhookSecret) {

  boolean configured() {
    return StringUtils.hasText(accountNumber)
        && StringUtils.hasText(bank)
        && StringUtils.hasText(webhookSecret);
  }

  /** The default record text would put the secret into any log that prints this object. */
  @Override
  public String toString() {
    return "SepayProperties[accountNumber=%s, bank=%s]".formatted(accountNumber, bank);
  }
}

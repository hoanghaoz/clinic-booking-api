package com.se100.clinic.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class SepayQrTest {

  private final SepayQr qr =
      new SepayQr(new SepayProperties("0123456789", "MBBank", "test-webhook-secret"));

  @Test
  void url_shouldCarryAccountBankAmountAndContent() {
    assertThat(qr.url("PKAB12CD34", new BigDecimal("5000.00")))
        .isEqualTo(
            "https://vietqr.app/img?acc=0123456789&bank=MBBank&amount=5000&des=PKAB12CD34"
                + "&template=compact");
  }

  @Test
  void properties_shouldNotPrintTheWebhookSecret() {
    var properties = new SepayProperties("0123456789", "MBBank", "test-webhook-secret");

    assertThat(properties.toString()).doesNotContain("test-webhook-secret");
  }

  @Test
  void properties_shouldBeConfigured_onlyWithAllThreeValues() {
    assertThat(new SepayProperties("0123456789", "MBBank", "s").configured()).isTrue();
    assertThat(new SepayProperties("", "MBBank", "s").configured()).isFalse();
    assertThat(new SepayProperties("0123456789", " ", "s").configured()).isFalse();
    assertThat(new SepayProperties("0123456789", "MBBank", null).configured()).isFalse();
  }
}

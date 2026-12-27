package com.se100.clinic.payment;

import java.math.BigDecimal;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

/** Builds the VietQR image a patient scans to transfer a deposit. */
@Component
@RequiredArgsConstructor
class SepayQr {

  private final SepayProperties sepay;

  /**
   * The address is not signed, so what it asks for is only a suggestion to the banking app: the
   * webhook decides what was really paid.
   */
  String url(String reference, BigDecimal amount) {
    return UriComponentsBuilder.fromUriString("https://vietqr.app/img")
        .queryParam("acc", sepay.accountNumber())
        .queryParam("bank", sepay.bank())
        .queryParam("amount", amount.toBigIntegerExact())
        .queryParam("des", reference)
        .queryParam("template", "compact")
        .encode()
        .toUriString();
  }
}

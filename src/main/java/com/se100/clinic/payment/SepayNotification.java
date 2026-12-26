package com.se100.clinic.payment;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * One movement of money on the watched account, as SePay reports it. {@code code} is the payment
 * code SePay found in the transfer content, null when it found none. The content itself is not
 * read: it holds the payer's name.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record SepayNotification(
    long id,
    String transactionDate,
    String accountNumber,
    String code,
    String transferType,
    BigDecimal transferAmount) {

  private static final DateTimeFormatter FORMAT =
      DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

  /** SePay writes Vietnam time without saying so. */
  Instant paidAt() {
    return LocalDateTime.parse(transactionDate, FORMAT).toInstant(ZoneOffset.ofHours(7));
  }
}

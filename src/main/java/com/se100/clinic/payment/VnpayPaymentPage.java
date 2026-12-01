package com.se100.clinic.payment;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Builds the signed address of VNPAY's payment page. Nothing is sent from the server. */
@Component
@RequiredArgsConstructor
class VnpayPaymentPage {

  private final VnpayProperties properties;
  private final VnpaySigner signer;

  /**
   * @param createDate the stored {@code vnp_CreateDate}, passed as is so the two can never differ
   */
  String url(
      String reference, BigDecimal amount, String createDate, Instant expiresAt, String clientIp) {
    return signer.paymentUrl(
        Map.ofEntries(
            Map.entry("vnp_Version", "2.1.0"),
            Map.entry("vnp_Command", "pay"),
            Map.entry("vnp_TmnCode", properties.tmnCode()),
            // VNPAY takes the amount in hundredths of a dong; a fraction here is a bug.
            Map.entry("vnp_Amount", Long.toString(amount.movePointRight(2).longValueExact())),
            Map.entry("vnp_CurrCode", "VND"),
            Map.entry("vnp_TxnRef", reference),
            Map.entry("vnp_OrderInfo", "Dat coc " + reference),
            Map.entry("vnp_OrderType", "other"),
            Map.entry("vnp_Locale", "vn"),
            Map.entry("vnp_ReturnUrl", properties.returnUrl()),
            Map.entry("vnp_IpAddr", clientIp),
            Map.entry("vnp_CreateDate", createDate),
            Map.entry("vnp_ExpireDate", VnpayTime.format(expiresAt))));
  }
}

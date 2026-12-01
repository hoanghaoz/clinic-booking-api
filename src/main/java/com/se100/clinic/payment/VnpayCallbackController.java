package com.se100.clinic.payment;

import com.se100.clinic.payment.PaymentDtos.IpnResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Called by VNPAY's servers, so it takes no token; the signature is the proof. It answers in
 * VNPAY's format, not in the API envelope, and always with status 200.
 */
@RestController
@RequestMapping("/api/v1/payments/vnpay")
@Tag(name = "Thanh toán")
@RequiredArgsConstructor
class VnpayCallbackController {

  private static final Logger log = LoggerFactory.getLogger(VnpayCallbackController.class);
  private final VnpayIpnService notifications;

  @GetMapping("/ipn")
  @Operation(summary = "VNPAY báo kết quả thanh toán, chỉ máy chủ VNPAY gọi")
  IpnResponse ipn(@RequestParam Map<String, String> params) {
    // Caught outside the transaction, so a failure to commit is answered the same way.
    try {
      return notifications.receive(params);
    } catch (RuntimeException error) {
      log.error(
          "VNPAY notification could not be processed, reference={}",
          loggable(params.get("vnp_TxnRef")),
          error);
      return IpnResponse.UNKNOWN_ERROR;
    }
  }

  /** The value may come from anyone, so only a plain reference reaches the log. */
  private static String loggable(String reference) {
    return reference != null && reference.matches("[0-9A-Za-z]{1,100}") ? reference : "(invalid)";
  }
}

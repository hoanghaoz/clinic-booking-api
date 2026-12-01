package com.se100.clinic.payment;

import com.se100.clinic.payment.PaymentDtos.IpnResponse;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Checks a notification from VNPAY and answers it, in the order VNPAY documents. */
@Service
@RequiredArgsConstructor
class VnpayIpnService {

  private final VnpaySigner signer;
  private final VnpayProperties vnpay;
  private final PaymentRepository payments;
  private final VnpaySettlementService settlement;
  private final Clock clock;

  @Transactional
  IpnResponse receive(Map<String, String> params) {
    // Nothing is read for a call that VNPAY did not sign: the address is public.
    if (!signer.verifyCallback(params)) {
      return IpnResponse.INVALID_SIGNATURE;
    }
    Optional<Payment> found =
        Optional.ofNullable(params.get("vnp_TxnRef"))
            .filter(reference -> vnpay.tmnCode().equals(params.get("vnp_TmnCode")))
            .flatMap(
                reference ->
                    payments.findByProviderAndProviderReference(
                        PaymentService.PROVIDER, reference));
    if (found.isEmpty()) {
      return IpnResponse.ORDER_NOT_FOUND;
    }
    Payment payment = found.get();
    if (!sameAmount(payment, params.get("vnp_Amount"))) {
      return IpnResponse.INVALID_AMOUNT;
    }
    VnpayResult result =
        new VnpayResult(
            params.get("vnp_ResponseCode"),
            params.get("vnp_TransactionStatus"),
            params.get("vnp_TransactionNo"),
            paidAt(params.get("vnp_PayDate")));
    return settlement.settle(payment, result)
        ? IpnResponse.CONFIRMED
        : IpnResponse.ALREADY_CONFIRMED;
  }

  /** VNPAY sends the amount times 100. */
  private static boolean sameAmount(Payment payment, String sent) {
    if (sent == null || !sent.matches("[0-9]{1,18}")) {
      return false;
    }
    return new BigDecimal(sent).compareTo(payment.getAmount().movePointRight(2)) == 0;
  }

  /** The pay date is optional, so the time of the call stands in for it when it is absent. */
  private Instant paidAt(String payDate) {
    return payDate == null || payDate.isBlank() ? clock.instant() : VnpayTime.parse(payDate);
  }
}

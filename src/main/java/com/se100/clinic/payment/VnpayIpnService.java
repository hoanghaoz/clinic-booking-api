package com.se100.clinic.payment;

import com.se100.clinic.payment.PaymentDtos.IpnResponse;
import java.time.Clock;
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
    Optional<Payment> found = payments.findForCallback(params, vnpay.tmnCode());
    if (found.isEmpty()) {
      return IpnResponse.ORDER_NOT_FOUND;
    }
    Payment payment = found.get();
    if (!payment.matchesVnpayAmount(params.get("vnp_Amount"))) {
      return IpnResponse.INVALID_AMOUNT;
    }
    VnpayResult result =
        new VnpayResult(
            params.get("vnp_ResponseCode"),
            params.get("vnp_TransactionStatus"),
            params.get("vnp_TransactionNo"),
            // The pay date is optional: the time of the call stands in for it.
            VnpayTime.parseOr(params.get("vnp_PayDate"), clock.instant()));
    return settlement.settle(payment, result)
        ? IpnResponse.CONFIRMED
        : IpnResponse.ALREADY_CONFIRMED;
  }
}

package com.se100.clinic.payment;

import com.se100.clinic.appointment.AppointmentDepositService;
import org.springframework.stereotype.Component;

/** Refuses to start when bookings would ask for a deposit that nobody can pay. */
@Component
class DepositGatewayCheck {

  DepositGatewayCheck(
      AppointmentDepositService deposits, VnpayProperties vnpay, SepayProperties sepay) {
    if (deposits.depositsEnabled() && !vnpay.configured() && !sepay.configured()) {
      throw new IllegalStateException(
          "DEPOSIT_PERCENT is above 0, so either VNP_TMNCODE and VNP_HASH_SECRET, or"
              + " SEPAY_ACCOUNT_NUMBER, SEPAY_BANK and SEPAY_WEBHOOK_SECRET must be set");
    }
  }
}

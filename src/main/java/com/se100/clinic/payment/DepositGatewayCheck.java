package com.se100.clinic.payment;

import com.se100.clinic.appointment.AppointmentDepositService;
import org.springframework.stereotype.Component;

/** Refuses to start when bookings would ask for a deposit that nobody can pay. */
@Component
class DepositGatewayCheck {

  DepositGatewayCheck(AppointmentDepositService deposits, VnpayProperties vnpay) {
    if (deposits.depositsEnabled() && !vnpay.configured()) {
      throw new IllegalStateException(
          "DEPOSIT_PERCENT is above 0, so VNP_TMNCODE and VNP_HASH_SECRET must both be set");
    }
  }
}

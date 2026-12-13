package com.se100.clinic.payment;

import com.se100.clinic.appointment.AppointmentDepositService;
import com.se100.clinic.appointment.AppointmentDepositService.CounterAppointment;
import com.se100.clinic.appointment.enums.AppointmentStatus;
import com.se100.clinic.employee.StaffService;
import com.se100.clinic.payment.PaymentDtos.CounterSettlement;
import com.se100.clinic.payment.PaymentDtos.OverpaymentRefundView;
import com.se100.clinic.payment.PaymentDtos.RefundedPart;
import com.se100.clinic.payment.SettlementDtos.Settlement;
import com.se100.clinic.payment.enums.RefundReason;
import com.se100.clinic.payment.enums.TransactionStatus;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.CommonErrorCode;
import com.se100.clinic.shared.error.ConflictException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Gives back what the clinic collected beyond the final amount of a visit, when staff at the desk
 * confirm it. Money that came through VNPAY is queued to go back there; money taken at the desk is
 * recorded as handed back.
 */
@Service
@RequiredArgsConstructor
class OverpaymentRefundService {
  private static final String DESCRIPTION = "Hoàn tiền thu dư của lượt khám";

  private final SettlementService settlements;
  private final AppointmentDepositService appointments;
  private final StaffService staff;
  private final PaymentRepository payments;
  private final RefundQueue refundQueue;

  private static CounterSettlement view(Settlement settlement) {
    return new CounterSettlement(
        settlement.baseFee(),
        settlement.additionalFees(),
        settlement.totalFee(),
        settlement.collected(),
        settlement.amountDue(),
        settlement.amountToReturn(),
        settlement.outcome());
  }

  /** What the patient owes or is owed, for the staff member who looks the appointment up. */
  @Transactional(readOnly = true)
  CounterSettlement settlementOf(String appointmentCode, UUID userPublicId) {
    CounterAppointment appointment = appointments.findForCounter(appointmentCode);
    requireStaffAt(userPublicId, appointment.clinicId());
    return view(settlements.settle(appointment.id()));
  }

  /**
   * Returns the whole overpayment. The appointment is locked while the amount is worked out, so two
   * confirmations at once return it once; the second finds nothing left and is refused.
   */
  @Transactional
  OverpaymentRefundView refundOverpayment(String appointmentCode, UUID userPublicId) {
    CounterAppointment appointment = appointments.findForCounter(appointmentCode);
    Long staffId = requireStaffAt(userPublicId, appointment.clinicId());
    // Until the visit is closed the doctor can still order services, and the fees would eat into
    // what was handed back. A completed appointment never goes back, so this read needs no lock.
    if (appointment.status() != AppointmentStatus.COMPLETED) {
      throw new ConflictException(
          PaymentErrorCode.VISIT_NOT_COMPLETED,
          "Chỉ hoàn tiền thu dư sau khi lượt khám đã đóng hồ sơ");
    }
    appointments.lockForSettlement(appointment.id());

    BigDecimal left = settlements.settle(appointment.id()).amountToReturn();
    if (left.signum() <= 0) {
      throw new ConflictException(
          PaymentErrorCode.NO_OVERPAYMENT, "Lượt khám này không có tiền thu dư để hoàn");
    }
    BigDecimal total = left;

    List<RefundedPart> parts = new ArrayList<>();
    for (RefundablePayment received : payments.receivedWithReturned(appointment.id())) {
      BigDecimal amount = received.room().min(left);
      if (amount.signum() <= 0) {
        continue;
      }
      Payment payment = received.payment();
      TransactionStatus status;
      /**
       * if provider made through vnpay , mark status pending. Otherwise, it will be refunded by
       * staff at desk -> mark success
       */
      if (PaymentService.PROVIDER.equals(payment.getProvider())) {
        refundQueue.add(payment, amount, RefundReason.OVERPAYMENT, DESCRIPTION, null);
        status = TransactionStatus.PENDING;
      } else {
        refundQueue.addHandedBack(payment, amount, RefundReason.OVERPAYMENT, DESCRIPTION, staffId);
        status = TransactionStatus.SUCCEEDED;
      }
      parts.add(new RefundedPart(payment.getMethod(), amount, status));
      left = left.subtract(amount);
      if (left.signum() == 0) {
        break;
      }
    }
    if (left.signum() > 0) {
      // The settlement counts exactly these payments, so something moved between the two reads.
      throw new IllegalStateException("Overpayment is larger than what can be refunded");
    }
    return new OverpaymentRefundView(total, parts);
  }

  private Long requireStaffAt(UUID userPublicId, Long clinicId) {
    return staff
        .findWorkingStaffIdAssignedToClinic(userPublicId, clinicId)
        .orElseThrow(
            () ->
                new BusinessException(
                    CommonErrorCode.FORBIDDEN, "Bạn không được phân công tại cơ sở này"));
  }
}

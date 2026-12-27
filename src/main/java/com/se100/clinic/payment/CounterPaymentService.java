package com.se100.clinic.payment;

import com.se100.clinic.appointment.AppointmentDepositService;
import com.se100.clinic.appointment.AppointmentDepositService.CounterAppointment;
import com.se100.clinic.appointment.AppointmentDepositService.LockedCounterAppointment;
import com.se100.clinic.appointment.enums.AppointmentStatus;
import com.se100.clinic.patient.PatientBookingService;
import com.se100.clinic.payment.PaymentDtos.CollectNow;
import com.se100.clinic.payment.PaymentDtos.CollectRequest;
import com.se100.clinic.payment.PaymentDtos.LedgerRefund;
import com.se100.clinic.payment.PaymentDtos.Receipt;
import com.se100.clinic.payment.enums.InvoiceStatus;
import com.se100.clinic.payment.enums.PaymentKind;
import com.se100.clinic.payment.enums.PaymentMethod;
import com.se100.clinic.payment.enums.TransactionStatus;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.CommonErrorCode;
import com.se100.clinic.shared.error.ConflictException;
import com.se100.clinic.shared.error.NotFoundException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records money the patient hands over at the desk. The money itself moves outside the system:
 * cash, a card terminal or a transfer the staff member has seen.
 */
@Service
@RequiredArgsConstructor
class CounterPaymentService {

  private final AppointmentDepositService appointments;
  private final PatientBookingService patients;
  private final SettlementService settlements;
  private final DeskAccess desk;
  private final PatientInvoices patientInvoices;
  private final PaymentRepository payments;
  private final RefundRepository refunds;
  private final Clock clock;

  /** What the desk may take now, or null when there is nothing to take. */
  CollectNow collectable(Long appointmentId, AppointmentStatus status, BigDecimal depositRequired) {
    return switch (status) {
      case HELD, CONFIRMED -> {
        BigDecimal paid =
            payments
                .receivedDeposit(appointmentId)
                .subtract(refunds.returnedDeposit(appointmentId));
        yield positive(PaymentKind.DEPOSIT, depositRequired.subtract(paid));
      }
      // A visit cannot be closed while money is owed, so everything is due once it has started.
      case CHECKED_IN, COMPLETED ->
          positive(PaymentKind.SETTLEMENT, settlements.settle(appointmentId).amountDue());
      case CANCELLED, EXPIRED, NO_SHOW -> null;
    };
  }

  /**
   * Records the payment. The appointment is locked while the amount is worked out, so two
   * confirmations at once take the money once.
   */
  @Transactional
  Receipt collect(String appointmentCode, UUID userPublicId, CollectRequest request) {
    if (request.method() == PaymentMethod.COMPANY_TRANSFER) {
      throw new BusinessException(
          CommonErrorCode.VALIDATION_ERROR, "Không thu chuyển khoản doanh nghiệp tại quầy");
    }
    LockedCounterAppointment appointment = appointments.lockForCounter(appointmentCode);
    Long staffId = desk.requireStaffAt(userPublicId, appointment.clinicId());
    requireCollectable(appointment);

    CollectNow due =
        collectable(appointment.id(), appointment.status(), appointment.depositRequired());
    if (due == null) {
      throw new ConflictException(
          PaymentErrorCode.NOTHING_TO_COLLECT, "Lịch hẹn không còn khoản nào cần thu");
    }
    if (due.amount().compareTo(request.amount()) != 0) {
      throw new ConflictException(
          PaymentErrorCode.AMOUNT_MISMATCH, "Số tiền không khớp với số cần thu, hãy tải lại");
    }

    Instant now = clock.instant();
    Invoice invoice =
        patientInvoices.ensureFor(
            appointment.id(),
            appointment.price(),
            () -> patients.fullName(appointment.patientId()));
    // A visit closed without an invoice gets its invoice here, and nobody would issue it later.
    if (appointment.status() == AppointmentStatus.COMPLETED
        && invoice.getStatus() == InvoiceStatus.DRAFT) {
      invoice.issue(now);
    }
    Payment payment = payments.save(payment(invoice, due, request.method(), staffId, now));
    if (due.kind() == PaymentKind.DEPOSIT) {
      appointments.confirmPaidHold(appointment.id());
    }
    return new Receipt(
        payment.getPublicId(),
        payment.getReceiptCode(),
        invoice.getCode(),
        payment.getKind(),
        payment.getMethod(),
        payment.getAmount(),
        payment.getPaidAt());
  }

  /** Records that a refund no job can send was given back to the patient by hand. */
  @Transactional
  LedgerRefund confirmHandedBack(String appointmentCode, UUID userPublicId, UUID refundPublicId) {
    CounterAppointment appointment = appointments.findForCounter(appointmentCode);
    Long staffId = desk.requireStaffAt(userPublicId, appointment.clinicId());
    Refund refund =
        refunds
            .findOfAppointment(refundPublicId, appointment.id())
            .orElseThrow(
                () ->
                    new NotFoundException(
                        PaymentErrorCode.REFUND_NOT_FOUND, "Không tìm thấy khoản hoàn tiền"));
    if (refunds.confirmHandedBack(refund.getId(), staffId, clock.instant()) == 0) {
      throw new ConflictException(
          PaymentErrorCode.REFUND_NOT_CONFIRMABLE,
          "Khoản hoàn này không chờ trả tay: đã hoàn rồi hoặc được hoàn qua VNPAY");
    }
    return LedgerService.line(
        refunds.findOfAppointment(refundPublicId, appointment.id()).orElseThrow());
  }

  private static void requireCollectable(LockedCounterAppointment appointment) {
    boolean collectable =
        switch (appointment.status()) {
          case HELD, CONFIRMED -> appointment.depositAccepted();
          case CHECKED_IN, COMPLETED -> true;
          case CANCELLED, EXPIRED, NO_SHOW -> false;
        };
    if (!collectable) {
      throw new ConflictException(
          PaymentErrorCode.APPOINTMENT_NOT_COLLECTABLE, "Lịch hẹn không còn nhận tiền");
    }
  }

  private static CollectNow positive(PaymentKind kind, BigDecimal amount) {
    return amount.signum() > 0 ? new CollectNow(kind, amount) : null;
  }

  private static Payment payment(
      Invoice invoice, CollectNow due, PaymentMethod method, Long staffId, Instant now) {
    String reference = UUID.randomUUID().toString().replace("-", "");
    Payment payment = new Payment();
    payment.setReceiptCode("PT-" + reference);
    payment.setIdempotencyKey(reference);
    payment.setInvoice(invoice);
    payment.setKind(due.kind());
    payment.setMethod(method);
    payment.setAmount(due.amount());
    payment.setStatus(TransactionStatus.SUCCEEDED);
    payment.setReceivedByStaffId(staffId);
    payment.setPaidAt(now);
    return payment;
  }
}

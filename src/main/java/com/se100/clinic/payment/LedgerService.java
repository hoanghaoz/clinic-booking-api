package com.se100.clinic.payment;

import com.se100.clinic.appointment.AppointmentDepositService;
import com.se100.clinic.appointment.AppointmentDepositService.CounterAppointment;
import com.se100.clinic.payment.PaymentDtos.Ledger;
import com.se100.clinic.payment.PaymentDtos.LedgerInvoice;
import com.se100.clinic.payment.PaymentDtos.LedgerLine;
import com.se100.clinic.payment.PaymentDtos.LedgerPayment;
import com.se100.clinic.payment.PaymentDtos.LedgerRefund;
import com.se100.clinic.payment.enums.TransactionStatus;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Everything the clinic recorded for the money of one appointment: its invoices (issued ones are
 * never edited, so a change shows up as an adjustment invoice), what was collected and what was
 * given back.
 */
@Service
@RequiredArgsConstructor
class LedgerService {
  static final Set<TransactionStatus> OPEN_REFUND =
      Set.of(TransactionStatus.PENDING, TransactionStatus.SUCCEEDED);

  private final AppointmentDepositService appointments;
  private final DeskAccess desk;
  private final InvoiceRepository invoices;
  private final InvoiceItemRepository invoiceItems;
  private final PaymentRepository payments;
  private final RefundRepository refunds;

  @Transactional(readOnly = true)
  Ledger ledgerOf(String appointmentCode, UUID userPublicId) {
    CounterAppointment appointment = appointments.findForCounter(appointmentCode);
    desk.requireStaffAt(userPublicId, appointment.clinicId());
    Long appointmentId = appointment.id();

    List<Invoice> all = invoices.findByAppointmentIdOrderById(appointmentId);
    Map<Long, String> codes = new HashMap<>();
    all.forEach(invoice -> codes.put(invoice.getId(), invoice.getCode()));
    Map<Long, List<LedgerLine>> lines = new HashMap<>();
    for (InvoiceItem item : invoiceItems.findAllOfAppointment(appointmentId)) {
      lines
          .computeIfAbsent(item.getInvoice().getId(), id -> new ArrayList<>())
          .add(
              new LedgerLine(
                  item.getType(),
                  item.getDescriptionSnapshot(),
                  item.getQuantity(),
                  item.getUnitPrice(),
                  item.getLineTotal(),
                  item.getVoidedAt() != null));
    }

    Set<Long> open =
        refunds.findAllOfAppointment(appointmentId).stream()
            .filter(r -> OPEN_REFUND.contains(r.getStatus()))
            .map(r -> r.getPayment().getId())
            .collect(Collectors.toSet());

    return new Ledger(
        all.stream()
            .map(
                invoice ->
                    new LedgerInvoice(
                        invoice.getPublicId(),
                        invoice.getCode(),
                        invoice.getKind(),
                        invoice.getPayer(),
                        codes.get(invoice.getAdjustsInvoiceId()),
                        invoice.getStatus(),
                        invoice.getTotalAmount(),
                        invoice.getIssuedAt(),
                        lines.getOrDefault(invoice.getId(), List.of())))
            .toList(),
        payments.findAllOfAppointment(appointmentId).stream()
            .map(payment -> line(payment, open.contains(payment.getId())))
            .toList(),
        refunds.findAllOfAppointment(appointmentId).stream().map(LedgerService::line).toList());
  }

  /**
   * @param refunded whether a refund of it is waiting or done, which rules out cancelling it
   */
  static LedgerPayment line(Payment payment, boolean refunded) {
    return new LedgerPayment(
        payment.getPublicId(),
        payment.getReceiptCode(),
        payment.getInvoice().getCode(),
        payment.getKind(),
        payment.getMethod(),
        payment.getAmount(),
        payment.getStatus(),
        payment.getPaidAt(),
        payment.takenAtDesk() && payment.getStatus() == TransactionStatus.SUCCEEDED && !refunded,
        payment.getCancelReason());
  }

  static LedgerRefund line(Refund refund) {
    return new LedgerRefund(
        refund.getPublicId(),
        refund.getCode(),
        refund.getPayment().getReceiptCode(),
        refund.getReason(),
        refund.getAmount(),
        refund.getStatus(),
        refund.getRefundedAt(),
        refund.awaitsHandBack());
  }
}

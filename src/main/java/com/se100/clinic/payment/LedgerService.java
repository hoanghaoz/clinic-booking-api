package com.se100.clinic.payment;

import com.se100.clinic.appointment.AppointmentDepositService;
import com.se100.clinic.appointment.AppointmentDepositService.CounterAppointment;
import com.se100.clinic.payment.PaymentDtos.Ledger;
import com.se100.clinic.payment.PaymentDtos.LedgerInvoice;
import com.se100.clinic.payment.PaymentDtos.LedgerLine;
import com.se100.clinic.payment.PaymentDtos.LedgerPayment;
import com.se100.clinic.payment.PaymentDtos.LedgerRefund;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
            .map(
                payment ->
                    new LedgerPayment(
                        payment.getPublicId(),
                        payment.getReceiptCode(),
                        payment.getInvoice().getCode(),
                        payment.getKind(),
                        payment.getMethod(),
                        payment.getAmount(),
                        payment.getStatus(),
                        payment.getPaidAt()))
            .toList(),
        refunds.findAllOfAppointment(appointmentId).stream()
            .map(
                refund ->
                    new LedgerRefund(
                        refund.getPublicId(),
                        refund.getCode(),
                        refund.getPayment().getReceiptCode(),
                        refund.getReason(),
                        refund.getAmount(),
                        refund.getStatus(),
                        refund.getRefundedAt()))
            .toList());
  }
}

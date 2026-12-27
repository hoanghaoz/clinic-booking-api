package com.se100.clinic.payment;

import com.se100.clinic.payment.enums.InvoiceItemType;
import com.se100.clinic.payment.enums.InvoiceKind;
import com.se100.clinic.payment.enums.InvoicePayer;
import com.se100.clinic.payment.enums.InvoiceStatus;
import java.math.BigDecimal;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The invoice of the visit itself that the patient pays, one per appointment. The caller holds a
 * lock on the appointment or on its visit, which keeps it one.
 */
@Component
@RequiredArgsConstructor
class PatientInvoices {
  private final InvoiceRepository invoices;
  private final InvoiceItemRepository invoiceItems;

  /**
   * Returns that invoice, creating it when there is none. A draft that lacks the price of the visit
   * gets it as its base fee line; an issued invoice is returned as it is.
   *
   * @param price what the patient pays for the visit, 0 under a corporate contract
   * @param buyerName asked only when an invoice has to be created
   */
  Invoice ensureFor(Long appointmentId, BigDecimal price, Supplier<String> buyerName) {
    Invoice invoice =
        invoices
            .findFirstByAppointmentIdAndPayerAndKindAndStatusNotOrderById(
                appointmentId, InvoicePayer.PATIENT, InvoiceKind.STANDARD, InvoiceStatus.VOID)
            .orElseGet(() -> create(appointmentId, buyerName.get()));
    String chargeKey = "APPOINTMENT:" + appointmentId;
    if (invoice.getStatus() != InvoiceStatus.DRAFT
        || price.signum() == 0
        || invoiceItems.existsByChargeKey(chargeKey)) {
      return invoice;
    }

    InvoiceItem fee = new InvoiceItem();
    fee.setInvoice(invoice);
    fee.setType(InvoiceItemType.BASE_FEE);
    fee.setChargeKey(chargeKey);
    fee.setDescriptionSnapshot("Phí khám theo lịch hẹn");
    fee.setUnitPrice(price);
    fee.setLineTotal(price);
    invoiceItems.save(fee);

    invoice.setSubtotal(invoice.getSubtotal().add(price));
    invoice.setTotalAmount(invoice.getTotalAmount().add(price));
    return invoices.save(invoice);
  }

  private Invoice create(Long appointmentId, String buyerName) {
    Invoice invoice = new Invoice();
    invoice.setCode("HD-" + UUID.randomUUID().toString().replace("-", ""));
    invoice.setAppointmentId(appointmentId);
    invoice.setBuyerNameSnapshot(buyerName);
    invoice.setSubtotal(BigDecimal.ZERO);
    invoice.setTotalAmount(BigDecimal.ZERO);
    return invoices.save(invoice);
  }
}

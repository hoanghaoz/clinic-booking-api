package com.se100.clinic.payment;

import com.se100.clinic.payment.enums.InvoiceItemType;
import com.se100.clinic.payment.enums.InvoiceKind;
import com.se100.clinic.payment.enums.InvoiceStatus;
import java.math.BigDecimal;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * <b>PUBLIC</b> — the only way other modules put a fee on an invoice. The examination module calls
 * it when a doctor orders a service that is not in the patient's package, so the invoice stays
 * owned by this module (no other module writes {@code invoices} itself).
 */
@Service
@RequiredArgsConstructor
public class InvoiceChargeService {

  private final InvoiceRepository invoices;
  private final InvoiceItemRepository invoiceItems;

  /**
   * Adds one ADDITIONAL line for a medical order to the open invoice of the appointment. When there
   * is none, it creates a DRAFT: an ADJUSTMENT of the issued invoice if the visit already has one,
   * otherwise a plain invoice. An ISSUED invoice is never changed. Joins the caller's transaction:
   * when the caller rolls back, the fee goes with it. Calling it twice for the same order adds
   * nothing the second time, so a retry never charges twice.
   */
  @Transactional
  public void addAdditionalCharge(
      Long appointmentId,
      String buyerName,
      Long medicalOrderId,
      String description,
      BigDecimal price) {
    String chargeKey = "ORDER:" + medicalOrderId;
    if (invoiceItems.existsByChargeKey(chargeKey)) {
      return;
    }
    Invoice invoice =
        invoices
            .findFirstByAppointmentIdAndStatusOrderById(appointmentId, InvoiceStatus.DRAFT)
            .orElseGet(() -> newDraft(appointmentId, buyerName));

    InvoiceItem line = new InvoiceItem();
    line.setInvoice(invoice);
    line.setType(InvoiceItemType.ADDITIONAL);
    line.setMedicalOrderId(medicalOrderId);
    line.setChargeKey(chargeKey);
    line.setDescriptionSnapshot(description);
    line.setUnitPrice(price);
    line.setLineTotal(price);
    invoiceItems.save(line);

    invoice.setSubtotal(invoice.getSubtotal().add(price));
    invoice.setTotalAmount(invoice.getTotalAmount().add(price));
    invoices.save(invoice);
  }

  private Invoice newDraft(Long appointmentId, String buyerName) {
    Invoice invoice = new Invoice();
    invoice.setCode(
        "HD-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase());
    invoice.setAppointmentId(appointmentId);
    invoice.setSubtotal(BigDecimal.ZERO);
    invoice.setTotalAmount(BigDecimal.ZERO);

    Invoice issued =
        invoices
            .findFirstByAppointmentIdAndKindAndStatusNotOrderById(
                appointmentId, InvoiceKind.STANDARD, InvoiceStatus.VOID)
            .filter(original -> original.getStatus() == InvoiceStatus.ISSUED)
            .orElse(null);
    if (issued == null) {
      invoice.setBuyerNameSnapshot(buyerName);
    } else {
      // The buyer is whoever the issued invoice was written to, not who is on the file today.
      invoice.setKind(InvoiceKind.ADJUSTMENT);
      invoice.setAdjustsInvoiceId(issued.getId());
      invoice.setPayer(issued.getPayer());
      invoice.setCompanyId(issued.getCompanyId());
      invoice.setContractId(issued.getContractId());
      invoice.setBuyerNameSnapshot(issued.getBuyerNameSnapshot());
      invoice.setBuyerAddressSnapshot(issued.getBuyerAddressSnapshot());
      invoice.setBuyerTaxCodeSnapshot(issued.getBuyerTaxCodeSnapshot());
    }
    return invoices.save(invoice);
  }
}

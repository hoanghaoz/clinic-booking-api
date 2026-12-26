package com.se100.clinic.payment;

import com.se100.clinic.payment.enums.InvoiceItemType;
import com.se100.clinic.payment.enums.InvoiceKind;
import com.se100.clinic.payment.enums.InvoicePayer;
import com.se100.clinic.payment.enums.InvoiceStatus;
import java.math.BigDecimal;
import java.time.Instant;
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

  /** The company that pays for a contract visit, as it is written on the invoice. */
  public record CompanyBuyer(
      Long companyId, Long contractId, String name, String address, String taxCode) {}

  /**
   * Issues the company's invoice for the package of a contract visit. The fees of services added
   * during the visit stay on the patient's invoices. Joins the caller's transaction; calling it
   * twice for an appointment bills the company once.
   */
  @Transactional
  public void issueCompanyInvoice(
      Long appointmentId, CompanyBuyer buyer, BigDecimal price, Instant at) {
    String chargeKey = "APPOINTMENT:" + appointmentId + ":COMPANY";
    if (price.signum() == 0 || invoiceItems.existsByChargeKey(chargeKey)) {
      return;
    }
    Invoice invoice = draft(appointmentId);
    invoice.setPayer(InvoicePayer.COMPANY);
    invoice.setCompanyId(buyer.companyId());
    invoice.setContractId(buyer.contractId());
    invoice.setBuyerNameSnapshot(buyer.name());
    invoice.setBuyerAddressSnapshot(buyer.address());
    invoice.setBuyerTaxCodeSnapshot(buyer.taxCode());
    invoice.setSubtotal(price);
    invoice.setTotalAmount(price);
    invoice.issue(at);
    invoices.save(invoice);

    InvoiceItem fee = new InvoiceItem();
    fee.setInvoice(invoice);
    fee.setType(InvoiceItemType.BASE_FEE);
    fee.setChargeKey(chargeKey);
    fee.setDescriptionSnapshot("Gói khám theo hợp đồng doanh nghiệp");
    fee.setUnitPrice(price);
    fee.setLineTotal(price);
    invoiceItems.save(fee);
  }

  private Invoice draft(Long appointmentId) {
    Invoice invoice = new Invoice();
    invoice.setCode(
        "HD-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase());
    invoice.setAppointmentId(appointmentId);
    return invoice;
  }

  private Invoice newDraft(Long appointmentId, String buyerName) {
    Invoice invoice = draft(appointmentId);
    invoice.setSubtotal(BigDecimal.ZERO);
    invoice.setTotalAmount(BigDecimal.ZERO);

    Invoice issued =
        invoices
            .findFirstByAppointmentIdAndPayerAndKindAndStatusNotOrderById(
                appointmentId, InvoicePayer.PATIENT, InvoiceKind.STANDARD, InvoiceStatus.VOID)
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

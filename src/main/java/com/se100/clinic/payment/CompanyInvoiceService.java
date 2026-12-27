package com.se100.clinic.payment;

import com.se100.clinic.payment.CompanyInvoiceDtos.CancelTransferRequest;
import com.se100.clinic.payment.CompanyInvoiceDtos.CompanyTransfer;
import com.se100.clinic.payment.CompanyInvoiceDtos.CompanyTransferRequest;
import com.se100.clinic.payment.CompanyInvoiceDtos.UnpaidInvoice;
import com.se100.clinic.payment.enums.PaymentKind;
import com.se100.clinic.payment.enums.PaymentMethod;
import com.se100.clinic.payment.enums.TransactionStatus;
import com.se100.clinic.shared.error.ConflictException;
import com.se100.clinic.shared.error.NotFoundException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * <b>PUBLIC</b> — the money companies pay for their invoices. The caller decides who may see or
 * record it; this module only knows the contract by its id.
 */
@Service
@RequiredArgsConstructor
public class CompanyInvoiceService {

  private final InvoiceRepository invoices;
  private final PaymentRepository payments;
  private final Clock clock;

  @Transactional(readOnly = true)
  public Page<UnpaidInvoice> unpaid(Long contractId, Pageable pageable) {
    return invoices
        .findUnpaidOfContract(contractId, pageable)
        .map(
            i ->
                new UnpaidInvoice(
                    i.getPublicId(), i.getCode(), i.getTotalAmount(), i.getIssuedAt()));
  }

  /**
   * Records one bank transfer that pays these invoices in full, as one payment per invoice so every
   * report that follows payments to invoices sees it.
   */
  @Transactional
  public CompanyTransfer recordTransfer(
      Long contractId, CompanyTransferRequest request, Long userId) {
    List<Invoice> chosen = invoices.lockOfContract(contractId, request.invoicePublicIds());
    if (chosen.size() != request.invoicePublicIds().size()) {
      throw new NotFoundException(
          PaymentErrorCode.INVOICE_NOT_FOUND,
          "Có hóa đơn không phải hóa đơn đã phát hành của hợp đồng này");
    }
    // Asked after the lock, so a payment committed a moment ago is seen.
    if (payments.existsByInvoiceInAndStatus(chosen, TransactionStatus.SUCCEEDED)) {
      throw new ConflictException(
          PaymentErrorCode.INVOICE_ALREADY_PAID, "Có hóa đơn đã được thanh toán, hãy tải lại");
    }
    BigDecimal total =
        chosen.stream().map(Invoice::getTotalAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    if (total.compareTo(request.amount()) != 0) {
      throw new ConflictException(
          PaymentErrorCode.AMOUNT_MISMATCH, "Số tiền không khớp với tổng các hóa đơn đã chọn");
    }
    String bankReference = request.bankReference().strip();
    // Cancelling goes by this reference, so it has to name one transfer.
    if (payments.existsByInvoiceContractIdAndProviderReferenceAndProviderIsNullAndStatus(
        contractId, bankReference, TransactionStatus.SUCCEEDED)) {
      throw new ConflictException(
          PaymentErrorCode.BANK_REFERENCE_USED, "Mã giao dịch này đã được ghi nhận cho hợp đồng");
    }
    Instant now = clock.instant();
    List<Payment> recorded =
        chosen.stream().map(invoice -> payment(invoice, bankReference, now)).toList();
    recorded.forEach(payment -> payment.setRecordedByUserId(userId));
    payments.saveAll(recorded);
    return new CompanyTransfer(total, recorded.stream().map(Payment::getReceiptCode).toList());
  }

  /** Cancels a transfer recorded by mistake; its invoices are unpaid again. */
  @Transactional
  public CompanyTransfer cancelTransfer(
      Long contractId, CancelTransferRequest request, Long userId) {
    List<Payment> recorded = payments.lockTransfer(contractId, request.bankReference().strip());
    if (recorded.isEmpty()) {
      throw new NotFoundException(
          PaymentErrorCode.TRANSFER_NOT_FOUND, "Không tìm thấy lần chuyển khoản mang mã này");
    }
    Instant now = clock.instant();
    recorded.forEach(payment -> payment.cancel(userId, request.reason().strip(), now));
    return new CompanyTransfer(
        recorded.stream().map(Payment::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add),
        recorded.stream().map(Payment::getReceiptCode).toList());
  }

  private static Payment payment(Invoice invoice, String bankReference, Instant now) {
    String reference = UUID.randomUUID().toString().replace("-", "");
    Payment payment = new Payment();
    payment.setReceiptCode("PT-" + reference);
    payment.setIdempotencyKey(reference);
    payment.setInvoice(invoice);
    payment.setKind(PaymentKind.SETTLEMENT);
    payment.setMethod(PaymentMethod.COMPANY_TRANSFER);
    payment.setAmount(invoice.getTotalAmount());
    payment.setStatus(TransactionStatus.SUCCEEDED);
    // No provider: the reference is the bank's and one transfer pays several invoices.
    payment.setProviderReference(bankReference);
    payment.setPaidAt(now);
    return payment;
  }
}

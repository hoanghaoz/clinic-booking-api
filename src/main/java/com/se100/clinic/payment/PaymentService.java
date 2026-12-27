package com.se100.clinic.payment;

import com.se100.clinic.appointment.AppointmentDepositService;
import com.se100.clinic.appointment.AppointmentDepositService.DepositRequest;
import com.se100.clinic.patient.PatientBookingService;
import com.se100.clinic.patient.PatientBookingService.BookingProfile;
import com.se100.clinic.payment.PaymentDtos.PaymentView;
import com.se100.clinic.payment.PaymentDtos.RefundView;
import com.se100.clinic.payment.PaymentDtos.ReturnView;
import com.se100.clinic.payment.PaymentDtos.StartedPayment;
import com.se100.clinic.payment.PaymentDtos.StartedTransfer;
import com.se100.clinic.payment.enums.InvoiceItemType;
import com.se100.clinic.payment.enums.InvoiceKind;
import com.se100.clinic.payment.enums.InvoicePayer;
import com.se100.clinic.payment.enums.InvoiceStatus;
import com.se100.clinic.payment.enums.PaymentKind;
import com.se100.clinic.payment.enums.PaymentMethod;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.ConflictException;
import com.se100.clinic.shared.error.NotFoundException;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class PaymentService {

  static final String PROVIDER = "VNPAY";
  static final String SEPAY = "SEPAY";

  /** SePay finds this prefix in the transfer content; the same one is set on its dashboard. */
  private static final String TRANSFER_PREFIX = "PK";

  private static final String TRANSFER_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
  private static final int TRANSFER_LENGTH = 8;
  private static final SecureRandom RANDOM = new SecureRandom();

  /** The longest a payment page stays open. */
  private static final Duration PAGE_LIFETIME = Duration.ofMinutes(15);

  private final VnpayProperties vnpay;
  private final VnpaySigner signer;
  private final VnpayPaymentPage page;
  private final SepayProperties sepay;
  private final SepayQr qr;
  private final AppointmentDepositService deposits;
  private final PatientBookingService patients;
  private final InvoiceRepository invoices;
  private final InvoiceItemRepository invoiceItems;
  private final PaymentRepository payments;
  private final RefundRepository refunds;
  private final Clock clock;

  /**
   * Records a new attempt to pay what is left of the deposit and returns its payment page. The
   * money is confirmed later, by VNPAY calling the server.
   */
  @Transactional
  StartedPayment startDeposit(Long userId, UUID appointmentPublicId, String clientIp) {
    requireGateway();
    OpenDeposit open = openDeposit(userId, appointmentPublicId);
    String reference = randomReference();

    Payment payment = newDeposit(open, PROVIDER, PaymentMethod.BANK_CARD, reference);
    payment.setVnpCreateDate(VnpayTime.format(open.now()));
    payment.setNextQueryAt(VnpayQuerySchedule.first(open.now()));
    payments.save(payment);

    return new StartedPayment(
        payment.getPublicId(),
        page.url(reference, open.due(), payment.getVnpCreateDate(), open.expiresAt(), clientIp),
        open.due(),
        open.expiresAt());
  }

  /**
   * Records a new bank transfer for what is left of the deposit and returns the QR to scan. SePay
   * reports the money when it reaches the account.
   */
  @Transactional
  StartedTransfer startSepayDeposit(Long userId, UUID appointmentPublicId) {
    if (!sepay.configured()) {
      throw notConfigured();
    }
    OpenDeposit open = openDeposit(userId, appointmentPublicId);
    String reference = transferReference();

    Payment payment = newDeposit(open, SEPAY, PaymentMethod.BANK_TRANSFER, reference);
    payments.save(payment);

    return new StartedTransfer(
        payment.getPublicId(),
        qr.url(reference, open.due()),
        sepay.bank(),
        sepay.accountNumber(),
        reference,
        open.due(),
        open.expiresAt());
  }

  private record OpenDeposit(
      DepositRequest request, Long patientId, BigDecimal due, Instant now, Instant expiresAt) {}

  /** Locks the appointment and works out what is left to pay and until when. */
  private OpenDeposit openDeposit(Long userId, UUID appointmentPublicId) {
    Long patientId = patientId(userId);
    DepositRequest deposit = deposits.lockForDeposit(appointmentPublicId, patientId);
    // Read after the lock, so a payment confirmed a moment ago is counted.
    BigDecimal paid =
        payments
            .receivedDeposit(deposit.appointmentId())
            .subtract(refunds.returnedDeposit(deposit.appointmentId()));
    BigDecimal due = deposit.depositRequired().subtract(paid);
    if (due.signum() <= 0) {
      throw new ConflictException(
          PaymentErrorCode.DEPOSIT_ALREADY_PAID, "Lịch hẹn đã trả đủ tiền cọc");
    }

    Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
    Instant latest = now.plus(PAGE_LIFETIME);
    Instant expiresAt =
        (deposit.payBefore().isBefore(latest) ? deposit.payBefore() : latest)
            .truncatedTo(ChronoUnit.SECONDS);
    return new OpenDeposit(deposit, patientId, due, now, expiresAt);
  }

  /** The reference is also what makes the attempt unique. */
  private Payment newDeposit(
      OpenDeposit open, String provider, PaymentMethod method, String reference) {
    Payment payment = new Payment();
    payment.setReceiptCode("PT-" + reference);
    payment.setInvoice(openInvoice(open.request(), open.patientId()));
    payment.setKind(PaymentKind.DEPOSIT);
    payment.setMethod(method);
    payment.setAmount(open.due());
    payment.setProvider(provider);
    payment.setProviderReference(reference);
    payment.setIdempotencyKey(reference);
    payment.setExpiresAt(open.expiresAt());
    return payment;
  }

  @Transactional(readOnly = true)
  PaymentView view(Long userId, UUID publicId) {
    Long patientId = patientId(userId);
    Payment payment = payments.findByPublicId(publicId).orElseThrow(PaymentService::notFound);
    UUID appointment =
        deposits
            .publicIdForPatient(payment.getInvoice().getAppointmentId(), patientId)
            .orElseThrow(PaymentService::notFound);
    return new PaymentView(
        payment.getPublicId(),
        appointment,
        payment.getStatus(),
        payment.getAmount(),
        payment.getExpiresAt(),
        payment.getPaidAt(),
        latestRefund(payment));
  }

  /**
   * The payment the customer's browser came back from. The parameters only find it: what is shown
   * is what is already recorded, and nothing is written, because anyone can replay the address.
   */
  @Transactional(readOnly = true)
  ReturnView returned(Map<String, String> params) {
    requireGateway();
    if (!signer.verifyCallback(params)) {
      throw new BusinessException(
          PaymentErrorCode.PAYMENT_SIGNATURE_INVALID, "Chữ ký của VNPAY không hợp lệ");
    }
    Payment payment =
        payments.findForCallback(params, vnpay.tmnCode()).orElseThrow(PaymentService::notFound);
    return new ReturnView(
        payment.getPublicId(), payment.getStatus(), payment.getAmount(), latestRefund(payment));
  }

  private RefundView latestRefund(Payment payment) {
    return refunds
        .findFirstByPaymentIdOrderByIdDesc(payment.getId())
        .map(r -> new RefundView(r.getStatus(), r.getAmount(), r.getRefundedAt()))
        .orElse(null);
  }

  private void requireGateway() {
    if (!vnpay.configured()) {
      throw notConfigured();
    }
  }

  private static BusinessException notConfigured() {
    return new BusinessException(
        PaymentErrorCode.PAYMENT_GATEWAY_NOT_CONFIGURED,
        "Thanh toán trực tuyến chưa được cấu hình");
  }

  /** One patient invoice per appointment: the caller's lock on the appointment keeps it so. */
  private Invoice openInvoice(DepositRequest deposit, Long patientId) {
    return invoices
        .findFirstByAppointmentIdAndPayerAndKindAndStatusNotOrderById(
            deposit.appointmentId(), InvoicePayer.PATIENT, InvoiceKind.STANDARD, InvoiceStatus.VOID)
        .orElseGet(() -> createInvoice(deposit, patientId));
  }

  private Invoice createInvoice(DepositRequest deposit, Long patientId) {
    Invoice invoice = new Invoice();
    invoice.setCode("HD-" + randomReference());
    invoice.setAppointmentId(deposit.appointmentId());
    invoice.setBuyerNameSnapshot(patients.fullName(patientId));
    invoice.setSubtotal(deposit.price());
    invoice.setTotalAmount(deposit.price());
    invoices.save(invoice);
    // A contract visit is billed to the company; the patient's invoice only holds the deposit.
    if (deposit.price().signum() == 0) {
      return invoice;
    }

    InvoiceItem fee = new InvoiceItem();
    fee.setInvoice(invoice);
    fee.setType(InvoiceItemType.BASE_FEE);
    fee.setChargeKey("APPOINTMENT:" + deposit.appointmentId());
    fee.setDescriptionSnapshot("Phí khám theo lịch hẹn");
    fee.setUnitPrice(deposit.price());
    fee.setLineTotal(deposit.price());
    invoiceItems.save(fee);
    return invoice;
  }

  private Long patientId(Long userId) {
    return patients
        .forUser(userId)
        .map(BookingProfile::id)
        .orElseThrow(
            () ->
                new ConflictException(
                    PaymentErrorCode.PATIENT_PROFILE_REQUIRED, "Cần liên kết hồ sơ bệnh nhân"));
  }

  private static String randomReference() {
    return UUID.randomUUID().toString().replace("-", "");
  }

  private static String transferReference() {
    StringBuilder reference = new StringBuilder(TRANSFER_PREFIX);
    for (int i = 0; i < TRANSFER_LENGTH; i++) {
      reference.append(TRANSFER_ALPHABET.charAt(RANDOM.nextInt(TRANSFER_ALPHABET.length())));
    }
    return reference.toString();
  }

  private static NotFoundException notFound() {
    return new NotFoundException(PaymentErrorCode.PAYMENT_NOT_FOUND, "Không tìm thấy giao dịch");
  }
}

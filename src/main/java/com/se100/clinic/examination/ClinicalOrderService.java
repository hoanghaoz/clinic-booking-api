package com.se100.clinic.examination;

import com.se100.clinic.examination.ClinicalDtos.CreateOrderRequest;
import com.se100.clinic.examination.ClinicalDtos.EnterResultRequest;
import com.se100.clinic.examination.ClinicalDtos.OrderDetail;
import com.se100.clinic.examination.ClinicalDtos.ResultCorrection;
import com.se100.clinic.examination.ClinicalDtos.ResultFile;
import com.se100.clinic.examination.ClinicalDtos.ResultValue;
import com.se100.clinic.examination.ClinicalRepository.CatalogItem;
import com.se100.clinic.examination.ClinicalRepository.LockedOrder;
import com.se100.clinic.examination.enums.MedicalOrderStatus;
import com.se100.clinic.examination.enums.MedicalResultStatus;
import com.se100.clinic.payment.InvoiceChargeService;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.ConflictException;
import com.se100.clinic.shared.error.NotFoundException;
import com.se100.clinic.violation.PatientViolationService;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Orders and their results (EXAM-04, EXAM-05, EXAM-06): the doctor adds a service that is not in
 * the patient's package, the function room (or the doctor) enters the result, the doctor in charge
 * verifies it. The summary service later publishes the verified results.
 *
 * <p>Life of a result: {@code DRAFT} (entered) → {@code VERIFIED} (doctor) → {@code RELEASED} (when
 * the summary is issued). A released result is never overwritten: the doctor in charge can correct
 * it and the old content is kept in {@code result_history}.
 */
@Service
@RequiredArgsConstructor
public class ClinicalOrderService {

  /** File types a result may carry: reports and medical images. */
  static final Set<String> FILE_EXTENSIONS = Set.of("pdf", "png", "jpg", "jpeg", "dcm");

  private static final DateTimeFormatter CODE_DATE = DateTimeFormatter.ofPattern("yyyyMMdd");

  private final VisitAccess access;
  private final ClinicalRepository clinical;
  private final ExaminationReadRepository reads;
  private final InvoiceChargeService charges;
  private final Clock clock;
  private final PatientViolationService violations;

  /** Who enters a result: a doctor (doctorId set) or function room staff (staffId set). */
  public record ResultAuthor(Long doctorId, Long staffId) {
    public static ResultAuthor doctor(Long doctorId) {
      return new ResultAuthor(doctorId, null);
    }

    public static ResultAuthor staff(Long staffId) {
      return new ResultAuthor(null, staffId);
    }
  }

  // ---- EXAM-04 -------------------------------------------------------------------------------

  /**
   * Orders one more service for the visit. The order and its fee are saved in one transaction, so a
   * failed fee also removes the order. An item already ordered in this visit (from the package or
   * an earlier click) is refused, which is also what stops a double submit from charging twice.
   */
  @Transactional
  public OrderDetail addOrder(UUID visitPublicId, Long doctorId, CreateOrderRequest request) {
    MedicalVisit visit = access.requireOwnedForUpdate(visitPublicId, doctorId);
    VisitAccess.requireOpen(visit);

    CatalogItem item =
        clinical
            .findItem(request.itemPublicId())
            .orElseThrow(
                () ->
                    new NotFoundException(
                        ExaminationErrorCode.ORDER_ITEM_NOT_FOUND, "Không tìm thấy hạng mục"));
    if (!item.active()) {
      throw new ConflictException(
          ExaminationErrorCode.ORDER_ITEM_INACTIVE,
          "Hạng mục " + item.name() + " đã ngừng hoạt động");
    }
    if (clinical.hasLiveOrder(visit.getId(), item.id())) {
      throw duplicated(item);
    }

    Instant now = clock.instant();
    Long orderId;
    try {
      orderId =
          clinical.insertAdditionalOrder(
              UUID.randomUUID(), newCode(now), visit.getId(), item, doctorId, now);
    } catch (DataIntegrityViolationException twoClicksAtOnce) {
      throw duplicated(item);
    }

    String buyer =
        reads
            .context(visit.getId())
            .map(context -> context.patient().fullName())
            .orElse("Bệnh nhân");
    charges.addAdditionalCharge(
        visit.getAppointmentId(), buyer, orderId, "Chỉ định thêm: " + item.name(), item.price());
    return clinical.orderDetail(orderId).orElseThrow();
  }

  /** Every order of the visit with its result, for the doctor in charge (EXAM-06). */
  @Transactional(readOnly = true)
  public List<OrderDetail> orders(UUID visitPublicId, Long doctorId) {
    return clinical.orderDetails(access.requireOwned(visitPublicId, doctorId).getId());
  }

  // ---- EXAM-05 -------------------------------------------------------------------------------

  /**
   * Saves the result of an order (replaces the previous one). Function room staff must work at the
   * clinic of the order; a doctor must be the one in charge of the visit.
   */
  @Transactional
  public OrderDetail saveResult(
      UUID orderPublicId, ResultAuthor author, EnterResultRequest request) {
    LockedOrder order = lock(orderPublicId);
    MedicalVisit visit = authorize(order, author);
    VisitAccess.requireOpen(visit);
    if (order.status() == MedicalOrderStatus.CANCELLED
        || order.status() == MedicalOrderStatus.DEFERRED) {
      throw new ConflictException(
          ExaminationErrorCode.ORDER_NOT_ACTIVE,
          "Hạng mục đã hủy hoặc hoãn, không thể nhập kết quả");
    }

    String text = blankToNull(request.resultText());
    String conclusion = blankToNull(request.resultConclusion());
    List<ResultValue> values = request.values() == null ? List.of() : request.values();
    List<ResultFile> files = request.files() == null ? List.of() : request.files();
    if (text == null && conclusion == null && values.isEmpty() && files.isEmpty()) {
      throw new BusinessException(
          ExaminationErrorCode.RESULT_EMPTY,
          "Kết quả phải có mô tả, kết luận, chỉ số hoặc tệp đính kèm");
    }
    files.forEach(ClinicalOrderService::requireValidFile);

    Instant now = clock.instant();
    if (order.resultStatus() == MedicalResultStatus.RELEASED) {
      if (author.doctorId() == null) {
        throw new ConflictException(
            ExaminationErrorCode.RESULT_RELEASED,
            "Kết quả đã công bố, chỉ bác sĩ phụ trách mới được đính chính");
      }
      OrderDetail before = clinical.orderDetail(order.id()).orElseThrow();
      List<ResultCorrection> history = new ArrayList<>(before.result().corrections());
      history.add(
          new ResultCorrection(
              now,
              author.doctorId(),
              before.result().text(),
              before.result().conclusion(),
              before.result().values(),
              before.result().files()));
      clinical.correctReleasedResult(
          order.id(), text, conclusion, values, files, history, author.doctorId(), now);
    } else {
      clinical.saveDraftResult(
          order.id(), text, conclusion, values, files, author.staffId(), author.doctorId(), now);
    }
    return clinical.orderDetail(order.id()).orElseThrow();
  }

  /** The doctor in charge confirms a draft result; confirming again changes nothing. */
  @Transactional
  public OrderDetail verifyResult(UUID orderPublicId, Long doctorId) {
    LockedOrder order = lock(orderPublicId);
    var makeup = clinical.makeupVisit(order.id());
    VisitAccess.requireOpen(access.requireOwned(makeup.orElse(order.visitId()), doctorId));
    if (order.resultStatus() == null) {
      throw new ConflictException(
          ExaminationErrorCode.RESULT_MISSING, "Hạng mục chưa có kết quả để xác minh");
    }
    if (order.resultStatus() == MedicalResultStatus.DRAFT) {
      Instant now = clock.instant();
      clinical.markVerified(order.id(), doctorId, now);
      if (makeup.isPresent()) clinical.releaseMakeupResultIfIssued(order.id(), now);
    }
    return clinical.orderDetail(order.id()).orElseThrow();
  }

  @Transactional
  public OrderDetail defer(UUID orderPublicId, Long doctorId, String reason) {
    LockedOrder order = lock(orderPublicId);
    MedicalVisit visit = access.requireOwned(order.visitId(), doctorId);
    VisitAccess.requireOpen(visit);
    if (order.status() == MedicalOrderStatus.DEFERRED) {
      return clinical.orderDetail(order.id()).orElseThrow();
    }
    if (order.status() == MedicalOrderStatus.COMPLETED
        || order.status() == MedicalOrderStatus.CANCELLED
        || order.resultStatus() != null) {
      throw new ConflictException(
          ExaminationErrorCode.ORDER_NOT_ACTIVE,
          "Chỉ hoãn hạng mục đang hoạt động và chưa có kết quả");
    }
    String explanation = reason.strip();
    clinical.deferOrder(order.id(), explanation);
    violations.recordPreparationNotFollowed(
        visit.getPatientId(), visit.getAppointmentId(), order.id(), explanation, clock.instant());
    return clinical.orderDetail(order.id()).orElseThrow();
  }

  // ---- helpers -------------------------------------------------------------------------------

  private LockedOrder lock(UUID orderPublicId) {
    return clinical
        .lockOrder(orderPublicId)
        .orElseThrow(
            () ->
                new NotFoundException(
                    ExaminationErrorCode.ORDER_NOT_FOUND, "Không tìm thấy hạng mục chỉ định"));
  }

  /** The visit of the order, after checking the author may write to it. */
  private MedicalVisit authorize(LockedOrder order, ResultAuthor author) {
    Long visit = clinical.makeupVisit(order.id()).orElse(order.visitId());
    if (author.doctorId() != null) {
      return access.requireOwned(visit, author.doctorId());
    }
    if (!clinical.staffWorksAtOrderClinic(author.staffId(), order.id())) {
      throw new BusinessException(
          ExaminationErrorCode.RESULT_NOT_PERMITTED,
          "Bạn không thuộc cơ sở thực hiện hạng mục này");
    }
    return access.get(visit);
  }

  private static void requireValidFile(ResultFile file) {
    String name = file.name().toLowerCase(Locale.ROOT);
    String extension = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1) : "";
    String url = file.url().toLowerCase(Locale.ROOT);
    boolean webAddress = url.startsWith("https://") || url.startsWith("http://");
    if (!FILE_EXTENSIONS.contains(extension) || !webAddress) {
      throw new BusinessException(
          ExaminationErrorCode.INVALID_RESULT_FILE,
          "Tệp \""
              + file.name()
              + "\" không hợp lệ: chỉ nhận "
              + FILE_EXTENSIONS
              + " và địa chỉ http(s)");
    }
  }

  private String newCode(Instant now) {
    LocalDate day = LocalDate.ofInstant(now, ZoneId.of("Asia/Ho_Chi_Minh"));
    String random = UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
    return "ORD-" + day.format(CODE_DATE) + "-" + random;
  }

  private static ConflictException duplicated(CatalogItem item) {
    return new ConflictException(
        ExaminationErrorCode.ORDER_ITEM_DUPLICATED,
        "Lượt khám đã có chỉ định " + item.name() + ", không thể chỉ định lại");
  }

  private static String blankToNull(String text) {
    return text == null || text.isBlank() ? null : text.trim();
  }
}

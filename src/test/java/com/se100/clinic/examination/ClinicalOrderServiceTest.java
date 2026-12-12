package com.se100.clinic.examination;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.se100.clinic.examination.ClinicalDtos.CreateOrderRequest;
import com.se100.clinic.examination.ClinicalDtos.EnterResultRequest;
import com.se100.clinic.examination.ClinicalDtos.OrderDetail;
import com.se100.clinic.examination.ClinicalDtos.OrderResult;
import com.se100.clinic.examination.ClinicalDtos.ResultFile;
import com.se100.clinic.examination.ClinicalDtos.ResultValue;
import com.se100.clinic.examination.ClinicalOrderService.ResultAuthor;
import com.se100.clinic.examination.ClinicalRepository.CatalogItem;
import com.se100.clinic.examination.ClinicalRepository.LockedOrder;
import com.se100.clinic.examination.ExaminationDtos.AppointmentSummary;
import com.se100.clinic.examination.ExaminationDtos.PatientSummary;
import com.se100.clinic.examination.ExaminationDtos.ScheduleSummary;
import com.se100.clinic.examination.ExaminationReadRepository.VisitContext;
import com.se100.clinic.examination.enums.MedicalOrderSource;
import com.se100.clinic.examination.enums.MedicalOrderStatus;
import com.se100.clinic.examination.enums.MedicalResultStatus;
import com.se100.clinic.examination.enums.MedicalVisitStatus;
import com.se100.clinic.payment.InvoiceChargeService;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.ErrorCode;
import com.se100.clinic.violation.PatientViolationService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

@ExtendWith(MockitoExtension.class)
class ClinicalOrderServiceTest {

  private static final long DOCTOR = 7L;
  private static final long STAFF = 9L;
  private static final Instant NOW = Instant.parse("2026-12-06T03:00:00Z");

  @Mock private MedicalVisitRepository visits;
  @Mock private ExaminationReadRepository reads;
  @Mock private ClinicalRepository clinical;
  @Mock private InvoiceChargeService charges;
  @Mock private PatientViolationService violations;

  private ClinicalOrderService service;

  @BeforeEach
  void setUp() {
    service =
        new ClinicalOrderService(
            new VisitAccess(visits, reads),
            clinical,
            reads,
            charges,
            Clock.fixed(NOW, ZoneId.of("Asia/Ho_Chi_Minh")),
            violations);
  }

  private MedicalVisit visit(MedicalVisitStatus status, Long primaryDoctorId) {
    MedicalVisit visit = new MedicalVisit();
    visit.setId(1L);
    visit.setAppointmentId(30L);
    visit.setPrimaryDoctorId(primaryDoctorId);
    visit.setStatus(status);
    // Ordering one more service locks the visit row, every other call reads it: a test uses one.
    lenient().when(visits.findByPublicId(visit.getPublicId())).thenReturn(Optional.of(visit));
    lenient()
        .when(visits.findForUpdateByPublicId(visit.getPublicId()))
        .thenReturn(Optional.of(visit));
    return visit;
  }

  private static CatalogItem item(boolean active) {
    return new CatalogItem(
        5L, "Xét nghiệm H.Pylori", "Nhịn ăn 6 giờ", new BigDecimal("250000"), active);
  }

  private static OrderDetail detail(OrderResult result) {
    return new OrderDetail(
        UUID.randomUUID(),
        "ORD-1",
        "Công thức máu",
        MedicalOrderSource.ADDITIONAL,
        MedicalOrderStatus.COMPLETED,
        new BigDecimal("250000"),
        NOW,
        result,
        null);
  }

  private static void assertFailsWith(ErrorCode expected, ThrowingCallable call) {
    assertThatThrownBy(call)
        .isInstanceOf(BusinessException.class)
        .extracting(e -> ((BusinessException) e).getErrorCode())
        .isEqualTo(expected);
  }

  // ---- addOrder ------------------------------------------------------------------------------

  @Test
  void addOrder_shouldCreateTheOrderAndChargeItOnce() {
    MedicalVisit visit = visit(MedicalVisitStatus.IN_PROGRESS, DOCTOR);
    CatalogItem item = item(true);
    UUID itemId = UUID.randomUUID();
    when(clinical.findItem(itemId)).thenReturn(Optional.of(item));
    when(clinical.hasLiveOrder(1L, 5L)).thenReturn(false);
    when(clinical.insertAdditionalOrder(any(), any(), eq(1L), eq(item), eq(DOCTOR), eq(NOW)))
        .thenReturn(100L);
    when(reads.context(1L))
        .thenReturn(
            Optional.of(
                new VisitContext(
                    DOCTOR,
                    new PatientSummary(UUID.randomUUID(), "Nguyễn Văn B", null, null, null),
                    new AppointmentSummary(UUID.randomUUID(), "AP-1", NOW, null, null),
                    new ScheduleSummary(UUID.randomUUID(), null, null, null))));
    OrderDetail created = detail(null);
    when(clinical.orderDetail(100L)).thenReturn(Optional.of(created));

    OrderDetail result =
        service.addOrder(visit.getPublicId(), DOCTOR, new CreateOrderRequest(itemId));

    assertThat(result).isSameAs(created);
    verify(charges)
        .addAdditionalCharge(
            30L,
            "Nguyễn Văn B",
            100L,
            "Chỉ định thêm: Xét nghiệm H.Pylori",
            new BigDecimal("250000"));
  }

  @Test
  void addOrder_shouldRefuseAnItemTheVisitAlreadyHas_withoutChargingAgain() {
    MedicalVisit visit = visit(MedicalVisitStatus.IN_PROGRESS, DOCTOR);
    UUID itemId = UUID.randomUUID();
    when(clinical.findItem(itemId)).thenReturn(Optional.of(item(true)));
    when(clinical.hasLiveOrder(1L, 5L)).thenReturn(true);

    assertFailsWith(
        ExaminationErrorCode.ORDER_ITEM_DUPLICATED,
        () -> service.addOrder(visit.getPublicId(), DOCTOR, new CreateOrderRequest(itemId)));
    verify(clinical, never()).insertAdditionalOrder(any(), any(), anyLong(), any(), any(), any());
    verify(charges, never()).addAdditionalCharge(any(), any(), any(), any(), any());
  }

  @Test
  void addOrder_shouldTreatTwoClicksAtOnceAsDuplicate_whenTheDatabaseConstraintFires() {
    MedicalVisit visit = visit(MedicalVisitStatus.IN_PROGRESS, DOCTOR);
    UUID itemId = UUID.randomUUID();
    when(clinical.findItem(itemId)).thenReturn(Optional.of(item(true)));
    when(clinical.hasLiveOrder(1L, 5L)).thenReturn(false);
    when(clinical.insertAdditionalOrder(any(), any(), anyLong(), any(), any(), any()))
        .thenThrow(new DuplicateKeyException("uq_medical_orders_visit_source_item_occurrence"));

    assertFailsWith(
        ExaminationErrorCode.ORDER_ITEM_DUPLICATED,
        () -> service.addOrder(visit.getPublicId(), DOCTOR, new CreateOrderRequest(itemId)));
    verify(charges, never()).addAdditionalCharge(any(), any(), any(), any(), any());
  }

  @Test
  void addOrder_shouldRejectUnknownAndInactiveItems() {
    MedicalVisit visit = visit(MedicalVisitStatus.IN_PROGRESS, DOCTOR);
    UUID unknown = UUID.randomUUID();
    UUID inactive = UUID.randomUUID();
    when(clinical.findItem(unknown)).thenReturn(Optional.empty());
    when(clinical.findItem(inactive)).thenReturn(Optional.of(item(false)));

    assertFailsWith(
        ExaminationErrorCode.ORDER_ITEM_NOT_FOUND,
        () -> service.addOrder(visit.getPublicId(), DOCTOR, new CreateOrderRequest(unknown)));
    assertFailsWith(
        ExaminationErrorCode.ORDER_ITEM_INACTIVE,
        () -> service.addOrder(visit.getPublicId(), DOCTOR, new CreateOrderRequest(inactive)));
  }

  @Test
  void addOrder_shouldRejectClosedVisitsAndOtherDoctors() {
    MedicalVisit closed = visit(MedicalVisitStatus.COMPLETED, DOCTOR);
    MedicalVisit foreign = visit(MedicalVisitStatus.IN_PROGRESS, 99L);
    CreateOrderRequest request = new CreateOrderRequest(UUID.randomUUID());

    assertFailsWith(
        ExaminationErrorCode.VISIT_CLOSED,
        () -> service.addOrder(closed.getPublicId(), DOCTOR, request));
    assertFailsWith(
        ExaminationErrorCode.VISIT_NOT_ASSIGNED,
        () -> service.addOrder(foreign.getPublicId(), DOCTOR, request));
    verify(charges, never()).addAdditionalCharge(any(), any(), any(), any(), any());
  }

  // ---- saveResult ----------------------------------------------------------------------------

  private LockedOrder lockedOrder(MedicalOrderStatus status, MedicalResultStatus resultStatus) {
    LockedOrder order = new LockedOrder(100L, UUID.randomUUID(), 1L, status, resultStatus);
    when(clinical.lockOrder(order.publicId())).thenReturn(Optional.of(order));
    return order;
  }

  private void openVisit() {
    MedicalVisit visit = new MedicalVisit();
    visit.setId(1L);
    visit.setAppointmentId(30L);
    visit.setPrimaryDoctorId(DOCTOR);
    visit.setStatus(MedicalVisitStatus.IN_PROGRESS);
    when(visits.findById(1L)).thenReturn(Optional.of(visit));
  }

  private static EnterResultRequest result() {
    return new EnterResultRequest(
        "Bình thường",
        null,
        List.of(new ResultValue("Hồng cầu", "4.5", "T/L", "3.8-5.5")),
        List.of(new ResultFile("phim.pdf", "https://files.example/phim.pdf")));
  }

  @Test
  void saveResult_shouldKeepAStaffEntryAsDraft() {
    LockedOrder order = lockedOrder(MedicalOrderStatus.WAITING, null);
    openVisit();
    when(clinical.staffWorksAtOrderClinic(STAFF, 100L)).thenReturn(true);
    OrderDetail saved = detail(null);
    when(clinical.orderDetail(100L)).thenReturn(Optional.of(saved));

    assertThat(service.saveResult(order.publicId(), ResultAuthor.staff(STAFF), result()))
        .isSameAs(saved);

    verify(clinical)
        .saveDraftResult(
            eq(100L), eq("Bình thường"), eq(null), any(), any(), eq(STAFF), eq(null), eq(NOW));
  }

  @Test
  void saveResult_shouldRefuseStaffOfAnotherClinic() {
    LockedOrder order = lockedOrder(MedicalOrderStatus.WAITING, null);
    when(clinical.staffWorksAtOrderClinic(STAFF, 100L)).thenReturn(false);

    assertFailsWith(
        ExaminationErrorCode.RESULT_NOT_PERMITTED,
        () -> service.saveResult(order.publicId(), ResultAuthor.staff(STAFF), result()));
    verify(clinical, never())
        .saveDraftResult(any(), any(), any(), any(), any(), any(), any(), any());
  }

  @Test
  void saveResult_shouldRefuseAnEmptyResultAndBadFiles() {
    LockedOrder order = lockedOrder(MedicalOrderStatus.WAITING, null);
    openVisit();
    when(clinical.staffWorksAtOrderClinic(STAFF, 100L)).thenReturn(true);

    assertFailsWith(
        ExaminationErrorCode.RESULT_EMPTY,
        () ->
            service.saveResult(
                order.publicId(),
                ResultAuthor.staff(STAFF),
                new EnterResultRequest("  ", null, List.of(), null)));
    assertFailsWith(
        ExaminationErrorCode.INVALID_RESULT_FILE,
        () ->
            service.saveResult(
                order.publicId(),
                ResultAuthor.staff(STAFF),
                new EnterResultRequest(
                    "ok",
                    null,
                    null,
                    List.of(new ResultFile("virus.exe", "https://x.example/a")))));
    assertFailsWith(
        ExaminationErrorCode.INVALID_RESULT_FILE,
        () ->
            service.saveResult(
                order.publicId(),
                ResultAuthor.staff(STAFF),
                new EnterResultRequest(
                    "ok", null, null, List.of(new ResultFile("a.pdf", "ftp://x.example/a.pdf")))));
  }

  @Test
  void saveResult_shouldRefuseCancelledOrDeferredOrders() {
    LockedOrder cancelled = lockedOrder(MedicalOrderStatus.CANCELLED, null);
    openVisit();
    when(clinical.staffWorksAtOrderClinic(STAFF, 100L)).thenReturn(true);

    assertFailsWith(
        ExaminationErrorCode.ORDER_NOT_ACTIVE,
        () -> service.saveResult(cancelled.publicId(), ResultAuthor.staff(STAFF), result()));
  }

  @Test
  void saveResult_shouldNotLetStaffOverwriteAReleasedResult() {
    LockedOrder order = lockedOrder(MedicalOrderStatus.COMPLETED, MedicalResultStatus.RELEASED);
    openVisit();
    when(clinical.staffWorksAtOrderClinic(STAFF, 100L)).thenReturn(true);

    assertFailsWith(
        ExaminationErrorCode.RESULT_RELEASED,
        () -> service.saveResult(order.publicId(), ResultAuthor.staff(STAFF), result()));
    verify(clinical, never())
        .saveDraftResult(any(), any(), any(), any(), any(), any(), any(), any());
  }

  @Test
  void saveResult_shouldKeepTheOldContentWhenTheDoctorCorrectsAReleasedResult() {
    LockedOrder order = lockedOrder(MedicalOrderStatus.COMPLETED, MedicalResultStatus.RELEASED);
    openVisit();
    OrderResult released =
        new OrderResult(
            MedicalResultStatus.RELEASED,
            "Cũ",
            "Kết luận cũ",
            List.of(),
            List.of(),
            NOW,
            NOW,
            NOW,
            List.of());
    when(clinical.orderDetail(100L)).thenReturn(Optional.of(detail(released)));

    service.saveResult(order.publicId(), ResultAuthor.doctor(DOCTOR), result());

    verify(clinical)
        .correctReleasedResult(
            eq(100L),
            eq("Bình thường"),
            eq(null),
            any(),
            any(),
            org.mockito.ArgumentMatchers.argThat(
                history ->
                    history.size() == 1
                        && "Cũ".equals(history.getFirst().previousText())
                        && Long.valueOf(DOCTOR).equals(history.getFirst().correctedByDoctorId())),
            eq(DOCTOR),
            eq(NOW));
    verify(clinical, never())
        .saveDraftResult(any(), any(), any(), any(), any(), any(), any(), any());
  }

  // ---- verifyResult --------------------------------------------------------------------------

  @Test
  void verifyResult_shouldMoveADraftToVerified_andIgnoreARepeat() {
    LockedOrder draft = lockedOrder(MedicalOrderStatus.COMPLETED, MedicalResultStatus.DRAFT);
    openVisit();
    when(clinical.orderDetail(100L)).thenReturn(Optional.of(detail(null)));

    service.verifyResult(draft.publicId(), DOCTOR);
    verify(clinical).markVerified(100L, DOCTOR, NOW);
  }

  @Test
  void verifyResult_shouldNotChangeAnAlreadyVerifiedResult() {
    LockedOrder verified = lockedOrder(MedicalOrderStatus.COMPLETED, MedicalResultStatus.VERIFIED);
    openVisit();
    when(clinical.orderDetail(100L)).thenReturn(Optional.of(detail(null)));

    service.verifyResult(verified.publicId(), DOCTOR);
    verify(clinical, never()).markVerified(any(), any(), any());
  }

  @Test
  void verifyResult_shouldRefuseAnOrderWithoutResult_andOtherDoctors() {
    LockedOrder none = lockedOrder(MedicalOrderStatus.WAITING, null);
    openVisit();

    assertFailsWith(
        ExaminationErrorCode.RESULT_MISSING, () -> service.verifyResult(none.publicId(), DOCTOR));
    assertFailsWith(
        ExaminationErrorCode.VISIT_NOT_ASSIGNED, () -> service.verifyResult(none.publicId(), 99L));
  }
}

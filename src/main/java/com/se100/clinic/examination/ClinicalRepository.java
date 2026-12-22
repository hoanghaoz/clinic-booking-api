package com.se100.clinic.examination;

import com.se100.clinic.examination.ClinicalDtos.OrderDetail;
import com.se100.clinic.examination.ClinicalDtos.OrderResult;
import com.se100.clinic.examination.ClinicalDtos.PrescriptionItem;
import com.se100.clinic.examination.ClinicalDtos.ResultCorrection;
import com.se100.clinic.examination.ClinicalDtos.ResultFile;
import com.se100.clinic.examination.ClinicalDtos.ResultValue;
import com.se100.clinic.examination.enums.MedicalDocumentStatus;
import com.se100.clinic.examination.enums.MedicalOrderSource;
import com.se100.clinic.examination.enums.MedicalOrderStatus;
import com.se100.clinic.examination.enums.MedicalResultStatus;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * SQL of the clinical services: orders, results, summary and prescription of a visit. Plain SQL
 * because the jsonb columns are written as text ({@code ?::jsonb}) and because the tables belong to
 * several modules (catalog items, clinics and staff), which share no JPA relations.
 */
@Repository
@RequiredArgsConstructor
class ClinicalRepository {

  record CatalogItem(Long id, String name, String instruction, BigDecimal price, boolean active) {}

  /** An order row locked for update, with just what the result rules need. */
  record LockedOrder(
      Long id,
      UUID publicId,
      Long visitId,
      MedicalOrderStatus status,
      MedicalResultStatus resultStatus) {}

  record VisitDocuments(
      String finalDiagnosis,
      String conclusion,
      Instant followupRecommendedAt,
      MedicalDocumentStatus summaryStatus,
      Instant summaryIssuedAt,
      List<PrescriptionItem> prescription,
      MedicalDocumentStatus prescriptionStatus,
      Instant prescribedAt) {}

  private static final TypeReference<List<ResultValue>> VALUES = new TypeReference<>() {};
  private static final TypeReference<List<ResultFile>> FILES = new TypeReference<>() {};
  private static final TypeReference<List<ResultCorrection>> CORRECTIONS = new TypeReference<>() {};
  private static final TypeReference<List<PrescriptionItem>> DRUGS = new TypeReference<>() {};

  private static final String ORDER_COLUMNS =
      """
      mo.id, mo.public_id, mo.code, mo.item_name_snapshot, mo.source, mo.status,
      mo.unit_price_snapshot, mo.ordered_at, mo.result_status, mo.result_text,
      mo.result_conclusion, mo.result_values::text as result_values,
      mo.result_files::text as result_files, mo.result_history::text as result_history,
      mo.performed_at, mo.verified_at, mo.released_at, mo.deferred_reason
      """;

  private final JdbcTemplate jdbc;
  private final JsonMapper json;

  // ---- orders --------------------------------------------------------------------------------

  Optional<CatalogItem> findItem(UUID itemPublicId) {
    return jdbc
        .query(
            "select id, name, instruction, price, active from medical_items where public_id = ?",
            (rs, rowNum) ->
                new CatalogItem(
                    rs.getLong("id"),
                    rs.getString("name"),
                    rs.getString("instruction"),
                    rs.getBigDecimal("price"),
                    rs.getBoolean("active")),
            itemPublicId)
        .stream()
        .findFirst();
  }

  /** True when the visit already has an order for the item that was not cancelled. */
  boolean hasLiveOrder(Long visitId, Long itemId) {
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            """
            select exists (select 1 from medical_orders
                           where visit_id = ? and item_id = ? and status <> 'CANCELLED')
            """,
            Boolean.class,
            visitId,
            itemId));
  }

  /** Inserts an ADDITIONAL order (not in the package) and returns its id. */
  Long insertAdditionalOrder(
      UUID publicId, String code, Long visitId, CatalogItem item, Long doctorId, Instant now) {
    return jdbc.queryForObject(
        """
        insert into medical_orders (
          public_id, code, visit_id, item_id, source, occurrence_no, ordered_by_doctor_id,
          item_name_snapshot, instruction_snapshot, unit_price_snapshot, status, ordered_at
        )
        values (?, ?, ?, ?, 'ADDITIONAL',
                (select coalesce(max(occurrence_no), 0) + 1 from medical_orders
                 where visit_id = ? and source = 'ADDITIONAL' and item_id = ?),
                ?, ?, ?, ?, 'ORDERED', ?)
        returning id
        """,
        Long.class,
        publicId,
        code,
        visitId,
        item.id(),
        visitId,
        item.id(),
        doctorId,
        item.name(),
        item.instruction(),
        item.price(),
        Timestamp.from(now));
  }

  void deferOrder(Long orderId, String reason) {
    jdbc.update(
        "update medical_orders set status = 'DEFERRED', deferred_reason = ? where id = ?",
        reason,
        orderId);
  }

  Optional<OrderDetail> orderDetail(Long orderId) {
    return jdbc
        .query(
            "select " + ORDER_COLUMNS + " from medical_orders mo where mo.id = ?",
            this::mapOrder,
            orderId)
        .stream()
        .findFirst();
  }

  List<OrderDetail> orderDetails(Long visitId) {
    return jdbc.query(
        "select "
            + ORDER_COLUMNS
            + " from medical_orders mo where mo.visit_id = ? or exists ("
            + "select 1 from medical_visits v join appointments a on a.id = v.appointment_id "
            + "where v.id = ? and v.id = mo.performed_visit_id and a.makeup_order_id = mo.id) order by mo.id",
        this::mapOrder,
        visitId,
        visitId);
  }

  /**
   * Codes of the orders that still lack a verified result; cancelled and deferred ones are skipped.
   */
  List<String> ordersWithoutVerifiedResult(Long visitId) {
    return jdbc.queryForList(
        """
        select code from medical_orders
        where visit_id = ? and status not in ('CANCELLED', 'DEFERRED')
          and (result_status is null or result_status = 'DRAFT')
        order by id
        """,
        String.class,
        visitId);
  }

  /** Names of the orders that block closing: no verified result yet, not cancelled or deferred. */
  List<String> pendingOrderNames(Long visitId) {
    return jdbc.queryForList(
        """
        select item_name_snapshot from medical_orders
        where visit_id = ? and status not in ('CANCELLED', 'DEFERRED')
          and (result_status is null or result_status = 'DRAFT')
        order by id
        """,
        String.class,
        visitId);
  }

  // ---- results -------------------------------------------------------------------------------

  Optional<Long> makeupVisit(Long order) {
    return jdbc
        .query(
            """
        select v.id from medical_orders mo join medical_visits v on v.id = mo.performed_visit_id
        join appointments a on a.id = v.appointment_id and a.makeup_order_id = mo.id
        where mo.id = ?
        """,
            (rs, row) -> rs.getLong(1),
            order)
        .stream()
        .findFirst();
  }

  void releaseMakeupResultIfIssued(Long order, Instant now) {
    jdbc.update(
        """
        update medical_orders mo set result_status = 'RELEASED', released_at = ?
        from medical_visits v where mo.id = ? and v.id = mo.visit_id
          and v.summary_status = 'ISSUED' and mo.result_status = 'VERIFIED'
        """,
        Timestamp.from(now),
        order);
  }

  Optional<LockedOrder> lockOrder(UUID orderPublicId) {
    return jdbc
        .query(
            """
            select id, public_id, visit_id, status, result_status
            from medical_orders where public_id = ? for update
            """,
            (rs, rowNum) ->
                new LockedOrder(
                    rs.getLong("id"),
                    rs.getObject("public_id", UUID.class),
                    rs.getLong("visit_id"),
                    MedicalOrderStatus.valueOf(rs.getString("status")),
                    rs.getString("result_status") == null
                        ? null
                        : MedicalResultStatus.valueOf(rs.getString("result_status"))),
            orderPublicId)
        .stream()
        .findFirst();
  }

  /**
   * True when the staff works at the clinic where the order is carried out: the clinic of the
   * routed room, or of the consulting room while the order is not routed yet.
   */
  boolean staffWorksAtOrderClinic(Long staffId, Long orderId) {
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            """
            select exists (
              select 1
              from medical_orders mo
              join medical_visits mv on mv.id = mo.visit_id
              join appointments a on a.id = mv.appointment_id
              join doctor_schedules ds on ds.id = a.schedule_id
              join rooms consulting on consulting.id = ds.room_id
              left join rooms routed on routed.id = mo.room_id
              join clinic_staffs cs on cs.clinic_id = coalesce(routed.clinic_id, consulting.clinic_id)
              where mo.id = ? and cs.staff_id = ?
            )
            """,
            Boolean.class,
            orderId,
            staffId));
  }

  /** First entry (or an edit before release): a draft that still has to be verified. */
  void saveDraftResult(
      Long orderId,
      String text,
      String conclusion,
      List<ResultValue> values,
      List<ResultFile> files,
      Long staffId,
      Long doctorId,
      Instant now) {
    jdbc.update(
        """
        update medical_orders
        set result_text = ?, result_conclusion = ?, result_values = ?::jsonb,
            result_files = ?::jsonb, result_status = 'DRAFT', status = 'COMPLETED',
            started_at = coalesce(started_at, ?), completed_at = ?, performed_at = ?,
            performed_by_staff_id = ?, performed_by_doctor_id = ?,
            verified_by_staff_id = null, verified_by_doctor_id = null, verified_at = null
        where id = ?
        """,
        text,
        conclusion,
        toJson(values),
        toJson(files),
        Timestamp.from(now),
        Timestamp.from(now),
        Timestamp.from(now),
        staffId,
        doctorId,
        orderId);
  }

  /** The doctor in charge changes a released result: the old one is kept in the history. */
  void correctReleasedResult(
      Long orderId,
      String text,
      String conclusion,
      List<ResultValue> values,
      List<ResultFile> files,
      List<ResultCorrection> history,
      Long doctorId,
      Instant now) {
    jdbc.update(
        """
        update medical_orders
        set result_text = ?, result_conclusion = ?, result_values = ?::jsonb,
            result_files = ?::jsonb, result_history = ?::jsonb, performed_at = ?,
            performed_by_doctor_id = ?, verified_by_doctor_id = ?, verified_at = ?
        where id = ?
        """,
        text,
        conclusion,
        toJson(values),
        toJson(files),
        toJson(history),
        Timestamp.from(now),
        doctorId,
        doctorId,
        Timestamp.from(now),
        orderId);
  }

  void markVerified(Long orderId, Long doctorId, Instant now) {
    jdbc.update(
        """
        update medical_orders
        set result_status = 'VERIFIED', verified_by_doctor_id = ?, verified_at = ?
        where id = ?
        """,
        doctorId,
        Timestamp.from(now),
        orderId);
  }

  /** Publishes every verified result of the visit; returns how many were published. */
  int releaseVerifiedResults(Long visitId, Instant now) {
    return jdbc.update(
        """
        update medical_orders set result_status = 'RELEASED', released_at = ?
        where visit_id = ? and result_status = 'VERIFIED'
        """,
        Timestamp.from(now),
        visitId);
  }

  // ---- summary and prescription ---------------------------------------------------------------

  VisitDocuments documents(Long visitId) {
    return jdbc.queryForObject(
        """
        select final_diagnosis, conclusion, followup_recommended_at, summary_status,
               summary_issued_at, prescription::text as prescription, prescription_status,
               prescribed_at
        from medical_visits where id = ?
        """,
        (rs, rowNum) ->
            new VisitDocuments(
                rs.getString("final_diagnosis"),
                rs.getString("conclusion"),
                instant(rs, "followup_recommended_at"),
                MedicalDocumentStatus.valueOf(rs.getString("summary_status")),
                instant(rs, "summary_issued_at"),
                fromJson(rs.getString("prescription"), DRUGS),
                MedicalDocumentStatus.valueOf(rs.getString("prescription_status")),
                instant(rs, "prescribed_at")),
        visitId);
  }

  void saveSummary(Long visitId, String finalDiagnosis, String conclusion, Instant followupAt) {
    jdbc.update(
        """
        update medical_visits
        set final_diagnosis = ?, conclusion = ?, followup_recommended_at = ?
        where id = ?
        """,
        finalDiagnosis,
        conclusion,
        followupAt == null ? null : Timestamp.from(followupAt),
        visitId);
  }

  void issueSummary(Long visitId, Instant now) {
    jdbc.update(
        "update medical_visits set summary_status = 'ISSUED', summary_issued_at = ? where id = ?",
        Timestamp.from(now),
        visitId);
  }

  void savePrescription(Long visitId, List<PrescriptionItem> items, Long doctorId) {
    jdbc.update(
        """
        update medical_visits
        set prescription = ?::jsonb, prescription_status = 'DRAFT',
            prescribed_by_doctor_id = ?, prescribed_at = null
        where id = ?
        """,
        toJson(items),
        doctorId,
        visitId);
  }

  void issuePrescription(Long visitId, Long doctorId, Instant now) {
    jdbc.update(
        """
        update medical_visits
        set prescription_status = 'ISSUED', prescribed_by_doctor_id = ?, prescribed_at = ?
        where id = ?
        """,
        doctorId,
        Timestamp.from(now),
        visitId);
  }

  // ---- mapping -------------------------------------------------------------------------------

  private OrderDetail mapOrder(ResultSet rs, int rowNum) throws SQLException {
    String resultStatus = rs.getString("result_status");
    OrderResult result =
        resultStatus == null
            ? null
            : new OrderResult(
                MedicalResultStatus.valueOf(resultStatus),
                rs.getString("result_text"),
                rs.getString("result_conclusion"),
                fromJson(rs.getString("result_values"), VALUES),
                fromJson(rs.getString("result_files"), FILES),
                instant(rs, "performed_at"),
                instant(rs, "verified_at"),
                instant(rs, "released_at"),
                fromJson(rs.getString("result_history"), CORRECTIONS));
    return new OrderDetail(
        rs.getObject("public_id", UUID.class),
        rs.getString("code"),
        rs.getString("item_name_snapshot"),
        MedicalOrderSource.valueOf(rs.getString("source")),
        MedicalOrderStatus.valueOf(rs.getString("status")),
        rs.getBigDecimal("unit_price_snapshot"),
        instant(rs, "ordered_at"),
        result,
        rs.getString("deferred_reason"));
  }

  private static Instant instant(ResultSet rs, String column) throws SQLException {
    Timestamp value = rs.getTimestamp(column);
    return value == null ? null : value.toInstant();
  }

  private String toJson(Object value) {
    return value == null ? null : json.writeValueAsString(value);
  }

  /** Empty list for a missing column, so callers never see null lists. */
  private <T> List<T> fromJson(String text, TypeReference<List<T>> type) {
    return text == null ? List.of() : json.readValue(text, type);
  }
}

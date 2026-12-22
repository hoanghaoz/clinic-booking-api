package com.se100.clinic.violation;

import com.se100.clinic.shared.annotation.AdminOnly;
import com.se100.clinic.shared.api.ApiResult;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.CommonErrorCode;
import jakarta.validation.constraints.Positive;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/reports")
@RequiredArgsConstructor
class ViolationReportController {
  private static final int LIMIT = 1000;
  private final JdbcClient db;
  private final Clock clock;

  record Filters(LocalDate fromDate, LocalDate toDate, Long clinicId) {}

  record Column(String key, String label) {}

  record Row(
      String kind,
      String code,
      String patientName,
      String clinicName,
      Instant occurredAt,
      Instant restrictedUntil) {}

  record Report(
      Filters filters,
      List<Column> columns,
      List<Row> rows,
      Map<String, Long> totals,
      boolean truncated) {}

  private record CountedRow(Row row, long count) {}

  @GetMapping("/violations")
  @AdminOnly
  ApiResult<Report> read(
      @RequestParam LocalDate fromDate,
      @RequestParam LocalDate toDate,
      @RequestParam(required = false) @Positive Long clinicId) {
    if (toDate.isBefore(fromDate) || toDate.isAfter(fromDate.plusDays(365))) {
      throw new BusinessException(
          CommonErrorCode.INVALID_REQUEST, "Khoảng ngày báo cáo phải hợp lệ và tối đa 366 ngày");
    }
    var data =
        db.sql(
                """
        with entries as (
          select 'LATE_CANCELLED' as kind, a.code, a.patient_id, h.old_schedule_id as schedule_id,
                 h.created_at as occurred_at, null::timestamptz as restricted_until
          from appointment_histories h join appointments a on a.id = h.appointment_id
          where h.action = 'LATE_CANCELLED'
          union all
          select 'NO_SHOW', a.code, v.patient_id, a.schedule_id, v.occurred_at, null::timestamptz
          from patient_violations v join appointments a on a.id = v.appointment_id
          where v.type = 'NO_SHOW' and v.revoked_at is null
          union all
          select 'RESTRICTED', a.code, v.patient_id, a.schedule_id,
                 v.booking_restricted_from, v.booking_restricted_until
          from patient_violations v join appointments a on a.id = v.appointment_id
          where v.revoked_at is null and v.booking_restricted_from <= :now
            and v.booking_restricted_until > :now
        ), filtered as (
          select e.*, p.full_name, c.name as clinic_name
          from entries e join patients p on p.id = e.patient_id
          join doctor_schedules s on s.id = e.schedule_id
          join rooms r on r.id = s.room_id join clinics c on c.id = r.clinic_id
          where (cast(:clinic as bigint) is null or c.id = :clinic)
            and e.occurred_at >= :start and e.occurred_at < :end
        ), distinct_rows as (
          select distinct on (kind, case when kind = 'RESTRICTED' then patient_id::text else code end) *
          from filtered order by kind, case when kind = 'RESTRICTED' then patient_id::text else code end,
            restricted_until desc nulls last, occurred_at desc
        ), ranked as (
          select *, count(*) over (partition by kind) as matching_count,
            row_number() over (partition by kind order by occurred_at desc, code) as position
          from distinct_rows
        )
        select * from ranked where position <= :limit order by kind, position
        """)
            .param("clinic", clinicId)
            .param("start", fromDate.atStartOfDay(clock.getZone()).toOffsetDateTime())
            .param("end", toDate.plusDays(1).atStartOfDay(clock.getZone()).toOffsetDateTime())
            .param("now", clock.instant().atOffset(java.time.ZoneOffset.UTC))
            .param("limit", LIMIT)
            .query(
                (rs, index) -> {
                  OffsetDateTime until = rs.getObject("restricted_until", OffsetDateTime.class);
                  return new CountedRow(
                      new Row(
                          rs.getString("kind"),
                          rs.getString("code"),
                          rs.getString("full_name"),
                          rs.getString("clinic_name"),
                          rs.getObject("occurred_at", OffsetDateTime.class).toInstant(),
                          until == null ? null : until.toInstant()),
                      rs.getLong("matching_count"));
                })
            .list();
    var totals =
        new java.util.LinkedHashMap<>(
            Map.of("LATE_CANCELLED", 0L, "NO_SHOW", 0L, "RESTRICTED", 0L));
    data.forEach(row -> totals.put(row.row().kind(), row.count()));
    return ApiResult.of(
        new Report(
            new Filters(fromDate, toDate, clinicId),
            List.of(
                new Column("kind", "Loại"),
                new Column("code", "Mã lịch"),
                new Column("patientName", "Bệnh nhân"),
                new Column("clinicName", "Cơ sở"),
                new Column("occurredAt", "Thời điểm"),
                new Column("restrictedUntil", "Khóa đến")),
            data.stream().map(CountedRow::row).toList(),
            totals,
            totals.values().stream().anyMatch(total -> total > LIMIT)));
  }
}

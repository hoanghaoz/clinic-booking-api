package com.se100.clinic.reporting;

import static com.se100.clinic.reporting.Report.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

/** Read-only operational adapters; financial and corporate reports are supplied by their owners. */
@Service
@RequiredArgsConstructor
class OperationalReportProvider implements ReportProvider {
  private final NamedParameterJdbcTemplate jdbc;
  private final Clock clock;

  @Override
  public Set<ReportCode> codes() {
    return Set.of(ReportCode.REP_01, ReportCode.REP_03);
  }

  @Override
  public Report create(ReportCode code, ReportFilter f) {
    Map<String, Object> params = new HashMap<>();
    params.put("from", f.fromDate());
    params.put("to", f.toDate());
    params.put("start", Timestamp.from(f.start()));
    params.put("end", Timestamp.from(f.end()));
    params.put("now", Timestamp.from(clock.instant()));
    String clinic = "";
    if (f.clinicId() != null) {
      clinic = " and rm.clinic_id = :clinic ";
      params.put("clinic", f.clinicId());
    }
    if (code == ReportCode.REP_03) return violations(f, params, clinic);

    String extra = clinic;
    if (f.doctorId() != null) {
      extra += " and ds.doctor_id=:doctor ";
      params.put("doctor", f.doctorId());
    }
    if (f.specialtyId() != null) {
      extra += " and ds.specialty_id=:specialty ";
      params.put("specialty", f.specialtyId());
    }
    params.put("group", f.groupBy().name().toLowerCase(Locale.ROOT));
    var rows =
        jdbc.queryForList(
            """
        select cast(date_trunc(:group, ds.work_date) as date) as period,
               c.name as "clinicName", sp.name as "specialtyName", d.name as "doctorName",
               sum(b.visits) as visits, sum(b.minutes) as "bookedMinutes",
               sum(cap.minutes) as "capacityMinutes",
               case when sum(cap.minutes)=0 then 0 else round(sum(b.minutes)*100.0/sum(cap.minutes),2) end as "occupancyPercent"
        from doctor_schedules ds join rooms rm on rm.id=ds.room_id
        join clinics c on c.id=rm.clinic_id join doctors d on d.id=ds.doctor_id
        join specialties sp on sp.id=ds.specialty_id
        cross join lateral (
          select count(*) as visits, coalesce(sum(extract(epoch from (a.end_at-a.start_at))/60),0) as minutes
          from appointments a where a.schedule_id=ds.id and
            (a.status in ('CONFIRMED','CHECKED_IN','COMPLETED','NO_SHOW')
             or (a.status='HELD' and a.hold_expires_at > :now))
        ) b
        cross join lateral (
          select coalesce(sum(extract(epoch from (s.end_at-s.start_at))/60),0) as minutes
          from doctor_schedule_slots s where s.schedule_id=ds.id and s.status='AVAILABLE'
        ) cap
        where ds.status <> 'CANCELLED' and ds.work_date >= :from and ds.work_date <= :to
        """
                + extra
                + """
        group by period, c.id, c.name, sp.id, sp.name, d.id, d.name
        order by period, c.id, sp.id, d.id limit 5001
        """,
            params);
    var columns =
        List.of(
            text("period", "Kỳ"),
            text("clinicName", "Cơ sở"),
            text("specialtyName", "Chuyên khoa"),
            text("doctorName", "Bác sĩ"),
            number("visits", "Lượt khám"),
            number("bookedMinutes", "Phút đã đặt"),
            number("capacityMinutes", "Phút khả dụng"),
            new Column("occupancyPercent", "Lấp đầy (%)", Type.PERCENT));
    var totals = sums(columns, rows);
    BigDecimal capacity = (BigDecimal) totals.get("capacityMinutes");
    totals.put(
        "occupancyPercent",
        capacity.signum() == 0
            ? BigDecimal.ZERO
            : ((BigDecimal) totals.get("bookedMinutes"))
                .multiply(BigDecimal.valueOf(100))
                .divide(capacity, 2, RoundingMode.HALF_UP));
    ReportFilter.checkSize(rows.size());
    return new Report(
        code, "Lượt khám và tỷ lệ lấp đầy", f, clock.instant(), columns, rows, totals);
  }

  private Report violations(ReportFilter f, Map<String, Object> params, String clinic) {
    var rows =
        jdbc.queryForList(
            """
        select p.public_id as "patientId", p.full_name as "patientName", 'LATE_CANCELLED' as type,
               h.created_at as "occurredAt", false as restricted
        from appointment_histories h join appointments a on a.id=h.appointment_id
        join patients p on p.id=a.patient_id join doctor_schedules ds on ds.id=a.schedule_id
        join rooms rm on rm.id=ds.room_id
        where h.action='LATE_CANCELLED' and h.created_at>=:start and h.created_at<:end
        """
                + clinic
                + """
        union all
        select p.public_id, p.full_name, v.type, v.occurred_at,
               coalesce(v.booking_restricted_from<=:now and v.booking_restricted_until>:now,false)
        from patient_violations v join patients p on p.id=v.patient_id
        join appointments a on a.id=v.appointment_id
        join doctor_schedules ds on ds.id=a.schedule_id join rooms rm on rm.id=ds.room_id
        where v.revoked_at is null and v.type='NO_SHOW'
          and ((v.occurred_at>=:start and v.occurred_at<:end)
            or (v.booking_restricted_from<=:now and v.booking_restricted_until>:now))
        """
                + clinic
                + " order by \"occurredAt\", \"patientId\" limit 5001",
            params);
    ReportFilter.checkSize(rows.size());
    var columns =
        List.of(
            text("patientId", "Mã hồ sơ"),
            text("patientName", "Bệnh nhân"),
            text("type", "Loại"),
            text("occurredAt", "Thời điểm"),
            text("restricted", "Đang hạn chế"));
    long late = rows.stream().filter(r -> "LATE_CANCELLED".equals(r.get("type"))).count();
    long noShow =
        rows.stream()
            .filter(r -> "NO_SHOW".equals(r.get("type")))
            .filter(
                r -> {
                  var at = ((Timestamp) r.get("occurredAt")).toInstant();
                  return !at.isBefore(f.start()) && at.isBefore(f.end());
                })
            .count();
    long restricted =
        rows.stream()
            .filter(r -> Boolean.TRUE.equals(r.get("restricted")))
            .map(r -> r.get("patientId"))
            .distinct()
            .count();
    return new Report(
        ReportCode.REP_03,
        "Hủy trễ, no-show và hạn chế đặt lịch",
        f,
        clock.instant(),
        columns,
        rows,
        row("lateCancelled", late, "noShow", noShow, "restrictedPatients", restricted));
  }
}

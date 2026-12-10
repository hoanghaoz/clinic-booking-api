package com.se100.clinic.appointment;

import com.se100.clinic.appointment.WaitlistDtos.WaitlistItem;
import com.se100.clinic.appointment.enums.WaitlistStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class WaitlistQueries {

  private static final String SELECT =
      """
      select w.public_id,
        s.public_id as schedule_public_id,
        c.id as clinic_id,
        c.name as clinic_name,
        d.id as doctor_id,
        d.name as doctor_name,
        sp.id as specialty_id,
        sp.name as specialty_name,
        sh.code as shift_code,
        s.work_date,
        w.requested_start_at,
        w.requested_end_at,
        coalesce(pv.consultation_minutes, ms.duration_minutes) as duration_minutes,
        mp.public_id as package_public_id,
        pv.name as package_name,
        pv.version as package_version,
        ms.public_id as service_public_id,
        ms.name as service_name,
        w.priority,
        w.status,
        case when w.status = 'WAITING' then (
          select count(*) + 1
          from appointment_waitlists q
          where q.schedule_id = w.schedule_id
            and q.status = 'WAITING'
            and (
              q.priority > w.priority
              or (q.priority = w.priority and q.created_at < w.created_at)
              or (q.priority = w.priority and q.created_at = w.created_at and q.id < w.id)
            )
        ) else null end as queue_position,
        a.public_id as offered_appointment_public_id,
        a.code as offered_appointment_code,
        a.start_at as offered_start_at,
        a.end_at as offered_end_at,
        a.deposit_required as offered_deposit_required,
        w.offer_expires_at,
        w.notified_at,
        w.created_at
      """;

  private static final String FROM =
      """
      from appointment_waitlists w
      join doctor_schedules s on s.id = w.schedule_id
      join shifts sh on sh.id = s.shift_id
      join doctors d on d.id = s.doctor_id
      join specialties sp on sp.id = s.specialty_id
      join rooms r on r.id = s.room_id
      join clinics c on c.id = r.clinic_id
      left join package_versions pv on pv.id = w.package_version_id
      left join medical_packages mp on mp.id = pv.package_id
      left join medical_services ms on ms.id = w.service_id
      left join appointments a on a.id = w.offered_appointment_id
      """;

  private final JdbcClient db;

  Page<WaitlistItem> forPatient(Long patientId, WaitlistStatus status, Pageable pageable) {
    String where =
        " where w.patient_id = :patientId" + (status == null ? "" : " and w.status = :status");
    String orderBy = orderByClause(pageable.getSort());
    var query =
        db.sql(SELECT + FROM + where + orderBy + " limit :size offset :offset")
            .param("patientId", patientId)
            .param("size", pageable.getPageSize())
            .param("offset", pageable.getOffset());
    var countQuery = db.sql("select count(*) " + FROM + where).param("patientId", patientId);
    if (status != null) {
      query = query.param("status", status.name());
      countQuery = countQuery.param("status", status.name());
    }
    var rows = query.query((rs, rowNum) -> mapRow(rs)).list();
    long total = countQuery.query(Long.class).single();
    return new PageImpl<>(rows, pageable, total);
  }

  Optional<WaitlistItem> findOne(UUID publicId, Long patientId) {
    return db.sql(SELECT + FROM + " where w.public_id = :publicId and w.patient_id = :patientId")
        .param("publicId", publicId)
        .param("patientId", patientId)
        .query((rs, rowNum) -> mapRow(rs))
        .optional();
  }

  private static String orderByClause(Sort sort) {
    if (sort == null || sort.isUnsorted() || isDefaultIdOnlySort(sort)) {
      return " order by case when w.status = 'OFFERED' then 0 when w.status = 'WAITING' then 1 else 2 end,"
          + " w.created_at desc, w.id desc";
    }
    StringBuilder sb = new StringBuilder(" order by ");
    boolean first = true;
    for (Sort.Order order : sort) {
      String column =
          switch (order.getProperty()) {
            case "createdAt" -> "w.created_at";
            case "requestedStartAt" -> "w.requested_start_at";
            case "priority" -> "w.priority";
            case "id" -> "w.id";
            default ->
                throw new IllegalArgumentException("Unsupported sort: " + order.getProperty());
          };
      if (!first) {
        sb.append(", ");
      }
      sb.append(column).append(order.isDescending() ? " desc" : " asc");
      first = false;
    }
    return sb.toString();
  }

  private static boolean isDefaultIdOnlySort(Sort sort) {
    var orders = sort.toList();
    return orders.size() == 1 && "id".equals(orders.getFirst().getProperty());
  }

  private static WaitlistItem mapRow(ResultSet rs) throws SQLException {
    Number queuePos = (Number) rs.getObject("queue_position");
    return new WaitlistItem(
        rs.getObject("public_id", UUID.class),
        rs.getObject("schedule_public_id", UUID.class),
        rs.getLong("clinic_id"),
        rs.getString("clinic_name"),
        rs.getLong("doctor_id"),
        rs.getString("doctor_name"),
        rs.getLong("specialty_id"),
        rs.getString("specialty_name"),
        rs.getString("shift_code"),
        rs.getObject("work_date", LocalDate.class),
        toInstant(rs.getObject("requested_start_at", OffsetDateTime.class)),
        toInstant(rs.getObject("requested_end_at", OffsetDateTime.class)),
        rs.getInt("duration_minutes"),
        rs.getObject("package_public_id", UUID.class),
        rs.getString("package_name"),
        rs.getString("package_version"),
        rs.getObject("service_public_id", UUID.class),
        rs.getString("service_name"),
        rs.getInt("priority"),
        WaitlistStatus.valueOf(rs.getString("status")),
        queuePos == null ? null : queuePos.intValue(),
        rs.getObject("offered_appointment_public_id", UUID.class),
        rs.getString("offered_appointment_code"),
        toInstant(rs.getObject("offered_start_at", OffsetDateTime.class)),
        toInstant(rs.getObject("offered_end_at", OffsetDateTime.class)),
        rs.getBigDecimal("offered_deposit_required"),
        toInstant(rs.getObject("offer_expires_at", OffsetDateTime.class)),
        toInstant(rs.getObject("notified_at", OffsetDateTime.class)),
        toInstant(rs.getObject("created_at", OffsetDateTime.class)));
  }

  private static Instant toInstant(OffsetDateTime value) {
    return value == null ? null : value.toInstant();
  }
}

package com.se100.clinic.examination;

import com.se100.clinic.examination.FeedbackDtos.FeedbackItem;
import com.se100.clinic.examination.FeedbackDtos.FeedbackSummary;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** The admin's queries over feedbacks: names come from other modules' tables, so plain SQL. */
@Repository
@RequiredArgsConstructor
class VisitFeedbackReadRepository {

  /** API sort field → column. Only these can reach the ORDER BY clause. */
  private static final Map<String, String> SORT_COLUMNS =
      Map.of(
          "createdAt", "f.created_at",
          "doctorRating", "f.doctor_rating",
          "serviceRating", "f.service_rating",
          "id", "f.id");

  private static final String FILTER =
      " where (?::bigint is null or f.doctor_id = ?) and (?::bigint is null or f.clinic_id = ?)";

  private final JdbcTemplate jdbc;

  Page<FeedbackItem> list(Long doctorId, Long clinicId, Pageable pageable) {
    Long total =
        jdbc.queryForObject(
            "select count(*) from visit_feedbacks f" + FILTER,
            Long.class,
            doctorId,
            doctorId,
            clinicId,
            clinicId);
    List<Object> params = new ArrayList<>(List.of());
    params.add(doctorId);
    params.add(doctorId);
    params.add(clinicId);
    params.add(clinicId);
    params.add(pageable.getPageSize());
    params.add(pageable.getOffset());
    List<FeedbackItem> items =
        jdbc.query(
            """
            select f.public_id, v.code as visit_code, p.full_name, f.doctor_id, d.name as doctor_name,
                   f.clinic_id, c.name as clinic_name, f.doctor_rating, f.service_rating,
                   f.comment, f.created_at
            from visit_feedbacks f
            join medical_visits v on v.id = f.visit_id
            join patients p on p.id = f.patient_id
            join doctors d on d.id = f.doctor_id
            join clinics c on c.id = f.clinic_id
            """
                + FILTER
                + " order by "
                + orderBy(pageable.getSort())
                + " limit ? offset ?",
            (rs, rowNum) ->
                new FeedbackItem(
                    rs.getObject("public_id", java.util.UUID.class),
                    rs.getString("visit_code"),
                    rs.getString("full_name"),
                    rs.getLong("doctor_id"),
                    rs.getString("doctor_name"),
                    rs.getLong("clinic_id"),
                    rs.getString("clinic_name"),
                    rs.getInt("doctor_rating"),
                    rs.getInt("service_rating"),
                    rs.getString("comment"),
                    rs.getTimestamp("created_at").toInstant()),
            params.toArray());
    return new PageImpl<>(items, pageable, total == null ? 0 : total);
  }

  FeedbackSummary summary(Long doctorId, Long clinicId) {
    return jdbc.queryForObject(
        "select count(*) as n, avg(f.doctor_rating) as doctor_avg,"
            + " avg(f.service_rating) as service_avg from visit_feedbacks f"
            + FILTER,
        (rs, rowNum) ->
            new FeedbackSummary(
                rs.getLong("n"),
                average(rs.getBigDecimal("doctor_avg")),
                average(rs.getBigDecimal("service_avg"))),
        doctorId,
        doctorId,
        clinicId,
        clinicId);
  }

  private static Double average(java.math.BigDecimal value) {
    return value == null ? null : value.setScale(2, java.math.RoundingMode.HALF_UP).doubleValue();
  }

  private static String orderBy(Sort sort) {
    List<String> parts = new ArrayList<>();
    for (Sort.Order order : sort) {
      String column = SORT_COLUMNS.get(order.getProperty());
      if (column != null) {
        parts.add(column + (order.isAscending() ? " asc" : " desc"));
      }
    }
    return parts.isEmpty() ? "f.created_at desc, f.id" : String.join(", ", parts);
  }
}

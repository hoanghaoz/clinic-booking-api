package com.se100.clinic.examination;

import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Only the completion milestone is exposed; HR never receives clinical documents. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ExaminationReportingService {
  private final NamedParameterJdbcTemplate jdbc;

  public Set<Long> completedAppointments(
      Collection<Long> appointmentIds, Instant from, Instant to) {
    if (appointmentIds.isEmpty()) return Set.of();
    String range = from == null ? "" : " and completed_at >= :from and completed_at < :to";
    Map<String, Object> params = new HashMap<>();
    params.put("ids", appointmentIds);
    params.put("from", from == null ? null : java.sql.Timestamp.from(from));
    params.put("to", to == null ? null : java.sql.Timestamp.from(to));
    return new HashSet<>(
        jdbc.queryForList(
            "select appointment_id from medical_visits where status = 'COMPLETED'"
                + " and appointment_id in (:ids)"
                + range,
            params,
            Long.class));
  }
}

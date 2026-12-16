package com.se100.clinic.patient;

import static com.se100.clinic.reporting.Report.*;

import com.se100.clinic.reporting.*;
import jakarta.persistence.EntityManager;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class PatientReportProvider implements ReportProvider {
  private final EntityManager em;
  private final Clock clock;

  @Override
  public Set<ReportCode> codes() {
    return Set.of(ReportCode.REP_04);
  }

  @Override
  public Report create(ReportCode code, ReportFilter filters) {
    Instant now = clock.instant();
    var patients =
        em.createQuery(
                """
        select p from Patient p where p.cardRevokedAt is null and p.cardNumber is not null
          and p.cardExpiresAt <= :threshold order by p.cardExpiresAt, p.id
        """,
                Patient.class)
            .setParameter("threshold", now.plus(Duration.ofDays(PatientService.EXPIRING_SOON_DAYS)))
            .setMaxResults(ReportFilter.MAX_ROWS + 1)
            .getResultList();
    ReportFilter.checkSize(patients.size());
    var rows =
        patients.stream()
            .map(
                p ->
                    row(
                        "patientCode",
                        p.getPublicId(),
                        "patientName",
                        p.getFullName(),
                        "cardNumber",
                        p.getCardNumber(),
                        "expiresAt",
                        p.getCardExpiresAt(),
                        "status",
                        PatientService.cardStatus(p, now).name()))
            .toList();
    var columns =
        List.of(
            text("patientCode", "Mã hồ sơ"),
            text("patientName", "Bệnh nhân"),
            text("cardNumber", "Số thẻ"),
            text("expiresAt", "Hết hạn"),
            text("status", "Trạng thái"));
    long expired = rows.stream().filter(r -> "EXPIRED".equals(r.get("status"))).count();
    return new Report(
        code,
        "Thẻ sắp hết hạn và đã hết hạn",
        filters,
        now,
        columns,
        rows,
        row("expired", expired, "expiringSoon", rows.size() - expired));
  }
}

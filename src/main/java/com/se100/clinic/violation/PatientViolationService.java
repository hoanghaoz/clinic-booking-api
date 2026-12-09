package com.se100.clinic.violation;

import com.se100.clinic.notification.InAppNotificationService;
import com.se100.clinic.notification.dtos.NotificationRequest;
import com.se100.clinic.notification.enums.NotificationChannel;
import com.se100.clinic.notification.enums.NotificationType;
import com.se100.clinic.violation.enums.PatientViolationType;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(propagation = Propagation.MANDATORY)
public class PatientViolationService {
  private final EntityManager em;
  private final InAppNotificationService notifications;
  private final ZoneId zone;

  public PatientViolationService(
      EntityManager em,
      InAppNotificationService notifications,
      @Value("${app.timezone}") String zone) {
    this.em = em;
    this.notifications = notifications;
    this.zone = ZoneId.of(zone);
  }

  public record NoShow(String code, int occurrences, Instant restrictedUntil) {}

  /** The caller holds the patient and appointment write locks. */
  public NoShow recordNoShow(
      Long patientId, Long appointmentId, Long staffId, Instant appointmentEnd, Instant now) {
    PatientViolation violation =
        create(
            patientId,
            appointmentId,
            PatientViolationType.NO_SHOW,
            "Bệnh nhân vắng hẹn",
            appointmentEnd);
    violation.setRecordedByStaffId(staffId);
    Instant cutoff = now.atZone(zone).minusMonths(6).toInstant();
    boolean inWindow = !appointmentEnd.isBefore(cutoff);
    int occurrences =
        (inWindow ? 1 : 0)
            + Math.toIntExact(
                em.createQuery(
                        """
        select count(v) from PatientViolation v
        where v.patientId = :patient and v.type = :type and v.revokedAt is null
          and v.occurredAt >= :cutoff and v.occurredAt <= :now
        """,
                        Long.class)
                    .setParameter("patient", patientId)
                    .setParameter("type", PatientViolationType.NO_SHOW)
                    .setParameter("cutoff", cutoff)
                    .setParameter("now", now)
                    .getSingleResult());
    violation.setOccurrenceCountSnapshot(occurrences);
    if (inWindow && occurrences >= 4) {
      Instant until = now.atZone(zone).plusMonths(3).toInstant();
      violation.setBookingRestrictedFrom(now);
      violation.setBookingRestrictedUntil(until);
      String deadline =
          DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy").withZone(zone).format(until);
      notifications.sendNotification(
          new NotificationRequest(
              NotificationType.BOOKING_RESTRICTED,
              patientId,
              "Tạm khóa đặt lịch trực tuyến",
              "Bạn có "
                  + occurrences
                  + " lần vắng hẹn trong 6 tháng. Mã vi phạm "
                  + violation.getCode()
                  + ". Bạn có thể đặt lịch trực tuyến lại từ "
                  + deadline
                  + ".",
              violation.getCode(),
              Set.of(NotificationChannel.IN_APP)));
    }
    em.persist(violation);
    return new NoShow(violation.getCode(), occurrences, violation.getBookingRestrictedUntil());
  }

  public void recordPreparationNotFollowed(
      Long patientId, Long appointmentId, Long orderId, String reason, Instant now) {
    PatientViolation violation =
        create(
            patientId, appointmentId, PatientViolationType.PREPARATION_NOT_FOLLOWED, reason, now);
    violation.setMedicalOrderId(orderId);
    em.persist(violation);
  }

  private static PatientViolation create(
      Long patientId, Long appointmentId, PatientViolationType type, String reason, Instant now) {
    PatientViolation violation = new PatientViolation();
    violation.setCode("VIO-" + UUID.randomUUID());
    violation.setPatientId(patientId);
    violation.setAppointmentId(appointmentId);
    violation.setType(type);
    violation.setDescription(reason);
    violation.setOccurredAt(now);
    return violation;
  }
}

package com.se100.clinic.appointment;

import com.se100.clinic.appointment.enums.WaitlistStatus;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface AppointmentWaitlistRepository extends JpaRepository<AppointmentWaitlist, Long> {

  record WaitingCandidate(Long id, Long patientId) {}

  record OverdueOffer(Long waitlistId, Long appointmentId, Long scheduleId) {}

  @Query(
      """
      select (count(w) > 0) from AppointmentWaitlist w
      where w.patientId = :patientId
        and w.scheduleId = :scheduleId
        and w.status in ('WAITING', 'OFFERED')
        and w.packageVersionId = :packageVersionId
        and w.requestedStartAt < :endAt
        and w.requestedEndAt > :startAt
      """)
  boolean existsOverlappingActivePackageEntry(
      Long patientId, Long scheduleId, Long packageVersionId, Instant startAt, Instant endAt);

  @Query(
      """
      select (count(w) > 0) from AppointmentWaitlist w
      where w.patientId = :patientId
        and w.scheduleId = :scheduleId
        and w.status in ('WAITING', 'OFFERED')
        and w.serviceId = :serviceId
        and w.requestedStartAt < :endAt
        and w.requestedEndAt > :startAt
      """)
  boolean existsOverlappingActiveServiceEntry(
      Long patientId, Long scheduleId, Long serviceId, Instant startAt, Instant endAt);

  @Query(
      """
      select new com.se100.clinic.appointment.AppointmentWaitlistRepository$WaitingCandidate(
          w.id, w.patientId)
      from AppointmentWaitlist w
      where w.scheduleId = :scheduleId
        and w.status = 'WAITING'
      order by w.priority desc, w.createdAt asc, w.id asc
      """)
  List<WaitingCandidate> findWaitingCandidates(Long scheduleId);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select w from AppointmentWaitlist w where w.id = :id")
  Optional<AppointmentWaitlist> findForUpdateById(Long id);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select w from AppointmentWaitlist w where w.publicId = :publicId")
  Optional<AppointmentWaitlist> findForUpdateByPublicId(UUID publicId);

  Optional<AppointmentWaitlist> findByPublicId(UUID publicId);

  Optional<AppointmentWaitlist> findByPublicIdAndPatientId(UUID publicId, Long patientId);

  @Modifying(flushAutomatically = true)
  @Query(
      """
      update AppointmentWaitlist w
      set w.status = :newStatus, w.updatedAt = :now
      where w.offeredAppointmentId = :appointmentId
        and w.status = 'OFFERED'
      """)
  int transitionOfferedByAppointmentId(Long appointmentId, WaitlistStatus newStatus, Instant now);

  @Modifying(flushAutomatically = true)
  @Query(
      """
      update AppointmentWaitlist w
      set w.notifiedAt = :notifiedAt, w.updatedAt = :notifiedAt
      where w.id = :id and w.notifiedAt is null
      """)
  int markNotified(Long id, Instant notifiedAt);

  @Query(
      """
      select new com.se100.clinic.appointment.AppointmentWaitlistRepository$OverdueOffer(
          w.id, w.offeredAppointmentId, w.scheduleId)
      from AppointmentWaitlist w
      join Appointment a on a.id = w.offeredAppointmentId
      where w.status = 'OFFERED'
        and w.offerExpiresAt is not null
        and w.offerExpiresAt <= :now
        and a.status = 'HELD'
        and a.depositRequired = 0
      order by w.offerExpiresAt asc, w.id asc
      """)
  List<OverdueOffer> findOverdueNoDepositOffers(Instant now);

  @Modifying(clearAutomatically = true)
  @Query(
      """
      update AppointmentWaitlist w
      set w.status = 'EXPIRED', w.updatedAt = :now
      where w.status = 'WAITING'
        and w.requestedEndAt <= :now
      """)
  int expirePastWaitingEntries(Instant now);
}

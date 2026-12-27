package com.se100.clinic.appointment;

import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface AppointmentRepository extends JpaRepository<Appointment, Long> {
  @Query(
      "select a from Appointment a where a.contractMemberId = :memberId "
          + "and a.status not in ('CANCELLED', 'EXPIRED') order by a.id")
  List<Appointment> findCorporateBooking(Long memberId);

  @Query(
      "select a from Appointment a where a.contractMemberId in :memberIds "
          + "and a.status not in ('CANCELLED', 'EXPIRED') order by a.id")
  List<Appointment> findCorporateBookings(Collection<Long> memberIds);

  String ACTIVE_FOR_BOOKING =
      """
      a.patientId = :patientId and a.id <> :excludedId and
      (a.status in ('CONFIRMED', 'CHECKED_IN') or
       (a.status = 'HELD' and a.holdExpiresAt > :now))
      """;

  @Query(
      "select (count(a) > 0) from Appointment a where "
          + ACTIVE_FOR_BOOKING
          + " and a.startAt < :endAt and a.endAt > :startAt")
  boolean overlaps(Long patientId, Instant startAt, Instant endAt, Instant now, Long excludedId);

  @Query(
      "select distinct a.scheduleId from Appointment a where "
          + ACTIVE_FOR_BOOKING
          + " and a.startAt >= :dayStart and a.startAt < :dayEnd")
  List<Long> activeScheduleIds(
      Long patientId, Instant dayStart, Instant dayEnd, Instant now, Long excludedId);

  @Query(
      "select a.id from Appointment a where a.status = 'HELD' and a.holdExpiresAt < :cutoff"
          + " order by a.holdExpiresAt, a.id")
  List<Long> holdsExpiredBefore(Instant cutoff);

  /** Reads the schedule alone, so the appointment itself can first be loaded under its lock. */
  @Query("select a.scheduleId from Appointment a where a.id = :id")
  Optional<Long> findScheduleId(Long id);

  /**
   * Locks the row until the transaction ends. The state is current only when the appointment was
   * not loaded earlier in the same transaction: otherwise Hibernate keeps the instance it already
   * has.
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select a from Appointment a where a.id = :id")
  Optional<Appointment> findForUpdateById(Long id);

  /** As {@link #findForUpdateById}, found by public id and only when it is this patient's. */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select a from Appointment a where a.publicId = :publicId and a.patientId = :patientId")
  Optional<Appointment> findForUpdateByPublicIdAndPatientId(UUID publicId, Long patientId);

  /** Reads the patient alone, so the patient can be locked before the appointment is loaded. */
  @Query("select a.patientId from Appointment a where a.id = :id")
  Optional<Long> findPatientId(Long id);

  @Query("select a.publicId from Appointment a where a.id = :id and a.patientId = :patientId")
  Optional<UUID> findPublicId(Long id, Long patientId);

  /** The price fixed when the appointment was booked. */
  @Query("select a.priceSnapshot from Appointment a where a.id = :id")
  Optional<BigDecimal> findPriceSnapshot(Long id);

  Optional<Appointment> findByPublicId(UUID publicId);

  /** The live follow-up appointment of a visit; a cancelled or expired one does not count. */
  @Query(
      "select a from Appointment a where a.followupVisitId = :visitId "
          + "and a.status not in ('CANCELLED', 'EXPIRED', 'NO_SHOW')")
  Optional<Appointment> findLiveFollowup(Long visitId);

  /** Found by the code the patient is given, which is stored in upper case. */
  Optional<Appointment> findByCode(String code);

  Optional<Appointment> findByPublicIdAndPatientId(UUID publicId, Long patientId);

  Optional<Appointment> findByQrTokenHash(String qrTokenHash);

  /** The id alone, so the caller can lock the row before loading it. */
  @Query("select a.id from Appointment a where a.code = :code")
  Optional<Long> findIdByCode(String code);
}

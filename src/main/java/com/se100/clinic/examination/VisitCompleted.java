package com.se100.clinic.examination;

import java.time.Instant;
import java.util.UUID;

/**
 * <b>PUBLIC</b> — cross-module event: a visit was closed. Published exactly once, inside the
 * transaction that closes the visit (the visit row is locked, a second close finds it COMPLETED).
 * Listen with {@code @TransactionalEventListener(phase = AFTER_COMMIT)} to react only to a close
 * that was kept. Used by corporate progress, reports and feedback.
 *
 * @param visitId internal id of the visit
 * @param visitPublicId public id of the visit
 * @param appointmentId internal id of the visit's appointment
 * @param patientId internal id of the patient
 * @param doctorId the doctor in charge
 * @param clinicId the clinic where the visit took place
 * @param completedAt when the record was closed
 */
public record VisitCompleted(
    Long visitId,
    UUID visitPublicId,
    Long appointmentId,
    Long patientId,
    Long doctorId,
    Long clinicId,
    Instant completedAt) {}

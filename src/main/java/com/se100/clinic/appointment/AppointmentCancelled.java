package com.se100.clinic.appointment;

/**
 * Published inside the transaction that cancels an appointment, while the appointment is locked. A
 * listener that runs before the commit writes in that same transaction.
 *
 * @param historyId the history row of the cancellation
 * @param byClinic true when the clinic cancelled, false when the patient did, online or through
 *     staff
 * @param refundPercent the part of the paid deposit to return: 100 when the clinic cancels, 0 when
 *     the patient cancels late
 */
public record AppointmentCancelled(
    Long appointmentId, Long historyId, boolean byClinic, int refundPercent) {}

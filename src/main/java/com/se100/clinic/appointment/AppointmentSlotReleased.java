package com.se100.clinic.appointment;

import java.time.Instant;

/**
 * Published inside the transaction that frees an appointment's slots (via cancellation, reschedule
 * or an unconfirmed waitlist offer). Waitlist listeners observe it after commit so offer
 * reservation runs in isolated transactions without interfering with that outcome or lock order.
 */
public record AppointmentSlotReleased(
    Long appointmentId,
    Long scheduleId,
    Instant releasedStartAt,
    Instant releasedEndAt,
    ReleaseCause cause) {

  public enum ReleaseCause {
    CANCELLED,
    RESCHEDULED,
    EXPIRED
  }
}

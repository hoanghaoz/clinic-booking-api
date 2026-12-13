package com.se100.clinic.notification.dtos;

import java.time.Instant;

/**
 * Queue message for an appointment that has just been confirmed. It carries everything the text
 * needs, so the consumer does not call back into the appointment module.
 *
 * @param appointmentCode also identifies the event: one confirmation per appointment
 * @param preparationInstruction may be null or blank when the booked product has none
 */
public record AppointmentConfirmedMessage(
    Long patientId,
    String appointmentCode,
    Instant startAt,
    String doctorName,
    String clinicName,
    String preparationInstruction) {
  public static AppointmentConfirmedMessage of(
      Long patientId,
      String appointmentCode,
      Instant startAt,
      String doctorName,
      String clinicName,
      String preparationInstruction) {
    return new AppointmentConfirmedMessage(
        patientId, appointmentCode, startAt, doctorName, clinicName, preparationInstruction);
  }
}

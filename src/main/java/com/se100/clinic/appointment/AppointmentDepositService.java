package com.se100.clinic.appointment;

import com.se100.clinic.shared.error.ConflictException;
import com.se100.clinic.shared.error.NotFoundException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** What the payment module may ask about an appointment's deposit. */
@Service
@RequiredArgsConstructor
public class AppointmentDepositService {
  private final AppointmentRepository appointments;
  private final BookingProperties properties;
  private final Clock clock;

  /** True when online bookings are asked to pay a deposit. */
  public boolean depositsEnabled() {
    return properties.depositPercent() > 0;
  }

  /**
   * Locks one of the patient's appointments and says what deposit it can take now. The caller owns
   * the transaction, so the answer stays true until it commits. The appointment must not have been
   * loaded earlier in that transaction.
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public DepositRequest lockForDeposit(UUID publicId, Long patientId) {
    Appointment appointment =
        appointments
            .findForUpdateByPublicIdAndPatientId(publicId, patientId)
            .orElseThrow(
                () ->
                    new NotFoundException(
                        ReservationErrorCode.APPOINTMENT_NOT_FOUND, "Không tìm thấy lịch hẹn"));
    Instant payBefore = payBefore(appointment);
    if (appointment.getDepositRequired().signum() <= 0
        || payBefore == null
        || !payBefore.isAfter(clock.instant())) {
      throw new ConflictException(
          ReservationErrorCode.APPOINTMENT_NOT_PAYABLE, "Lịch hẹn không còn nhận tiền cọc");
    }
    return new DepositRequest(
        appointment.getId(),
        appointment.getPriceSnapshot(),
        appointment.getDepositRequired(),
        payBefore);
  }

  /** The latest moment a deposit may be paid; null when the appointment takes none. */
  private static Instant payBefore(Appointment appointment) {
    Instant holdExpiresAt = appointment.getHoldExpiresAt();
    Instant startAt = appointment.getStartAt();
    return switch (appointment.getStatus()) {
      // Rescheduling keeps the hold deadline, which can then fall after the new start.
      case HELD ->
          holdExpiresAt == null || holdExpiresAt.isBefore(startAt) ? holdExpiresAt : startAt;
      case CONFIRMED -> startAt;
      default -> null;
    };
  }

  /** The public id of an appointment, empty when it is not this patient's. */
  @Transactional(readOnly = true)
  public Optional<UUID> publicIdForPatient(Long appointmentId, Long patientId) {
    return appointments.findPublicId(appointmentId, patientId);
  }

  /**
   * @param price the booked price
   * @param depositRequired the whole deposit, including anything already paid
   * @param payBefore the start of the visit, or the end of the hold when that comes first
   */
  public record DepositRequest(
      Long appointmentId, BigDecimal price, BigDecimal depositRequired, Instant payBefore) {}
}

package com.se100.clinic.appointment;

import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Listens for committed appointment cancellations and reschedules, then triggers priority waitlist
 * matching for the released schedule. Failures are logged and never affect the already-committed
 * cancellation or reschedule.
 */
@Component
@RequiredArgsConstructor
class WaitlistSlotReleasedListener {

  private static final Logger log = LoggerFactory.getLogger(WaitlistSlotReleasedListener.class);
  private final WaitlistOfferService offerService;

  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
  void onSlotReleased(AppointmentSlotReleased event) {
    try {
      offerService.offerReleasedSlot(event.scheduleId());
    } catch (RuntimeException error) {
      log.error(
          "Failed to process waitlist after {} of appointment {} on schedule {}",
          event.cause(),
          event.appointmentId(),
          event.scheduleId(),
          error);
    }
  }
}

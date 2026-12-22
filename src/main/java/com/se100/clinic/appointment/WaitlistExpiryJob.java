package com.se100.clinic.appointment;

import com.se100.clinic.appointment.AppointmentWaitlistRepository.OverdueOffer;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class WaitlistExpiryJob {

  private static final Logger log = LoggerFactory.getLogger(WaitlistExpiryJob.class);
  private final WaitlistExpiryService expiry;

  /** One transaction per offer so a failure on one entry does not block the rest. */
  @Scheduled(cron = "${app.waitlist.expiry-cron:0 * * * * *}")
  void expireWaitlistEntries() {
    for (OverdueOffer candidate : expiry.overdueNoDepositOffers()) {
      try {
        if (expiry.expireOffer(candidate)) {
          log.info(
              "Expired waitlist offer {} and released appointment {}",
              candidate.waitlistId(),
              candidate.appointmentId());
        }
      } catch (RuntimeException error) {
        log.error(
            "Could not expire waitlist offer {} (appointment {})",
            candidate.waitlistId(),
            candidate.appointmentId(),
            error);
      }
    }
    try {
      int expiredWaiting = expiry.expirePastWaitingEntries();
      if (expiredWaiting > 0) {
        log.info("Expired {} past WAITING waitlist entries", expiredWaiting);
      }
    } catch (RuntimeException error) {
      log.error("Could not expire past WAITING waitlist entries", error);
    }
  }
}

package com.se100.clinic.appointment;

import com.se100.clinic.metric.Metrics;
import com.se100.clinic.metric.MetricsJob;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class HoldExpiryJob {

  private static final Logger log = LoggerFactory.getLogger(HoldExpiryJob.class);
  private final AppointmentHoldService holds;
  private final Metrics metrics;

  /** One transaction per appointment, so a failure leaves the others to expire. */
  @Scheduled(cron = "${app.booking.hold-expiry-cron:0 * * * * *}")
  void expireUnpaidHolds() {
    for (Long appointmentId : holds.overdueHolds()) {
      try {
        if (holds.expire(appointmentId)) {
          log.info("Expired the unpaid hold of appointment {}", appointmentId);
        }
      } catch (RuntimeException error) {
        log.error("Could not expire the hold of appointment {}", appointmentId, error);
        metrics.jobFailed(MetricsJob.HOLD_EXPIRY);
      }
    }
  }
}

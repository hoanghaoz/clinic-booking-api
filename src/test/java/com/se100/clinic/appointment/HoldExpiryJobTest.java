package com.se100.clinic.appointment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.se100.clinic.metric.Metrics;
import com.se100.clinic.metric.MetricsJob;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;

class HoldExpiryJobTest {
  private final AppointmentHoldService holds = mock(AppointmentHoldService.class);
  private final Metrics metrics = mock(Metrics.class);
  private final HoldExpiryJob job = new HoldExpiryJob(holds, metrics);

  @Test
  void expireUnpaidHolds_shouldCarryOn_whenOneAppointmentFails() {
    when(holds.overdueHolds()).thenReturn(List.of(1L, 2L));
    doThrow(new IllegalStateException("lock timeout")).when(holds).expire(1L);

    job.expireUnpaidHolds();

    verify(holds).expire(2L);
    verify(metrics).jobFailed(MetricsJob.HOLD_EXPIRY);
  }

  /** The test profile turns the schedule off, so a broken default would not show up elsewhere. */
  @Test
  void job_shouldRunEveryMinuteByDefault() throws NoSuchMethodException {
    String cron =
        HoldExpiryJob.class
            .getDeclaredMethod("expireUnpaidHolds")
            .getAnnotation(Scheduled.class)
            .cron();

    String resolved = new MockEnvironment().resolveRequiredPlaceholders(cron);

    assertThat(CronExpression.isValidExpression(resolved)).isTrue();
    assertThat(resolved).isEqualTo("0 * * * * *");
  }
}

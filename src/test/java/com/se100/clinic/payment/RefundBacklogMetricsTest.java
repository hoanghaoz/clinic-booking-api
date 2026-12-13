package com.se100.clinic.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

class RefundBacklogMetricsTest {
  private final RefundRepository refunds = mock(RefundRepository.class);
  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
  private final RefundBacklogMetrics backlog = new RefundBacklogMetrics(registry, refunds);

  @Test
  void refresh_shouldReportTheRefundsNotYetSent() {
    when(refunds.countWaitingToBeSent()).thenReturn(3L);

    backlog.refresh();

    assertThat(registry.get("refund_pending").gauge().value()).isEqualTo(3);
  }
}

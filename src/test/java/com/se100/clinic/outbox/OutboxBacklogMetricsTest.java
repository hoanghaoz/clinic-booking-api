package com.se100.clinic.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.se100.clinic.outbox.enums.OutboxStatus;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

class OutboxBacklogMetricsTest {
  private final OutboxRepository repository = mock(OutboxRepository.class);
  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
  private final OutboxBacklogMetrics backlog = new OutboxBacklogMetrics(registry, repository);

  @Test
  void refresh_shouldReportTheNumberOfPendingMessages() {
    when(repository.countByStatus(OutboxStatus.PENDING)).thenReturn(7L);

    backlog.refresh();

    assertThat(registry.get("outbox_pending").gauge().value()).isEqualTo(7);
  }

  @Test
  void refresh_shouldReportTheNumberOfFailedMessages() {
    when(repository.countByStatus(OutboxStatus.FAILED)).thenReturn(2L);

    backlog.refresh();

    assertThat(registry.get("outbox_failed").gauge().value()).isEqualTo(2);
  }
}

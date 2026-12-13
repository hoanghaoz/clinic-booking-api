package com.se100.clinic.payment;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.se100.clinic.metric.Metrics;
import com.se100.clinic.metric.MetricsJob;
import com.se100.clinic.payment.RefundQueryService.DueRefund;
import java.time.Clock;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class RefundQueryJobTest {

  /** Without credentials nothing can be signed, and no refund may lose one of its queries. */
  @Test
  void run_shouldDoNothing_whenVnpayIsNotConfigured() {
    var queries = mock(RefundQueryService.class);
    var client = mock(VnpayClient.class);
    var properties = new VnpayProperties("", "", "p", "a", "r", "i", null, null);

    new RefundQueryJob(properties, queries, client, Clock.systemUTC(), mock(Metrics.class))
        .queryRefundOutcomes();

    verifyNoInteractions(queries, client);
  }

  @Test
  void run_shouldCountTheFailure_whenARefundCannotBeChecked() {
    var queries = mock(RefundQueryService.class);
    var metrics = mock(Metrics.class);
    var due = mock(DueRefund.class);
    when(queries.claimNext(any())).thenReturn(Optional.of(due), Optional.empty());
    doThrow(new IllegalStateException("boom")).when(queries).apply(any(), any());
    var properties = new VnpayProperties("code", "secret", "p", "a", "r", "i", null, null);

    new RefundQueryJob(properties, queries, mock(VnpayClient.class), Clock.systemUTC(), metrics)
        .queryRefundOutcomes();

    verify(metrics).jobFailed(MetricsJob.REFUND_QUERY);
  }
}

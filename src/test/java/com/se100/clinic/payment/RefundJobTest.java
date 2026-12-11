package com.se100.clinic.payment;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.se100.clinic.metric.Metrics;
import com.se100.clinic.metric.MetricsJob;
import com.se100.clinic.payment.RefundSendService.RefundCall;
import java.time.Clock;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class RefundJobTest {

  /** Without credentials nothing can be signed, and no refund may be claimed for nothing. */
  @Test
  void run_shouldDoNothing_whenVnpayIsNotConfigured() {
    var sends = mock(RefundSendService.class);
    var client = mock(VnpayClient.class);
    var properties = new VnpayProperties("", "", "p", "a", "r", "i", null, null);

    new RefundJob(properties, sends, client, Clock.systemUTC(), mock(Metrics.class))
        .sendPendingRefunds();

    verifyNoInteractions(sends, client);
  }

  @Test
  void run_shouldCountTheFailure_whenARefundCannotBeSent() {
    var sends = mock(RefundSendService.class);
    var client = mock(VnpayClient.class);
    var metrics = mock(Metrics.class);
    var call = mock(RefundCall.class, RETURNS_DEEP_STUBS);
    when(sends.claimNext(any())).thenReturn(Optional.of(call), Optional.empty());
    when(client.refund(any())).thenThrow(new IllegalStateException("boom"));
    var properties = new VnpayProperties("code", "secret", "p", "a", "r", "i", null, null);

    new RefundJob(properties, sends, client, Clock.systemUTC(), metrics).sendPendingRefunds();

    verify(metrics).jobFailed(MetricsJob.REFUND_SEND);
  }
}

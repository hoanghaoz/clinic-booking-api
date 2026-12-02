package com.se100.clinic.payment;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import org.junit.jupiter.api.Test;

class RefundQueryJobTest {

  /** Without credentials nothing can be signed, and no refund may lose one of its queries. */
  @Test
  void run_shouldDoNothing_whenVnpayIsNotConfigured() {
    var queries = mock(RefundQueryService.class);
    var client = mock(VnpayClient.class);
    var properties = new VnpayProperties("", "", "p", "a", "r", "i", null, null);

    new RefundQueryJob(properties, queries, client, Clock.systemUTC()).queryRefundOutcomes();

    verifyNoInteractions(queries, client);
  }
}

package com.se100.clinic.payment;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import org.junit.jupiter.api.Test;

class RefundJobTest {

  /** Without credentials nothing can be signed, and no refund may be claimed for nothing. */
  @Test
  void run_shouldDoNothing_whenVnpayIsNotConfigured() {
    var sends = mock(RefundSendService.class);
    var client = mock(VnpayClient.class);
    var properties = new VnpayProperties("", "", "p", "a", "r", "i", null, null);

    new RefundJob(properties, sends, client, Clock.systemUTC()).sendPendingRefunds();

    verifyNoInteractions(sends, client);
  }
}

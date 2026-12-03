package com.se100.clinic.payment;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * Tests of what the server asks VNPAY. One fake gateway serves them all, so they share a single
 * application context. The jobs are off in the test profile; each test runs the job itself.
 */
@TestPropertySource(properties = "app.payment.vnpay.read-timeout=2s")
abstract class AbstractVnpayGatewayIntegrationTest extends AbstractVnpayIntegrationTest {
  protected static final FakeVnpay VNPAY = FakeVnpay.start();

  @DynamicPropertySource
  static void fakeGateway(DynamicPropertyRegistry registry) {
    registry.add("app.payment.vnpay.api-url", VNPAY::url);
  }

  @BeforeEach
  void gatewayStartsFresh() {
    VNPAY.reset();
  }

  protected static void await(CountDownLatch latch) {
    try {
      latch.await(20, TimeUnit.SECONDS);
    } catch (InterruptedException error) {
      Thread.currentThread().interrupt();
    }
  }
}

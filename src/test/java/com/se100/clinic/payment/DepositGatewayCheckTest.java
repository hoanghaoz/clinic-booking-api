package com.se100.clinic.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.se100.clinic.appointment.AppointmentDepositService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class DepositGatewayCheckTest {

  @Test
  void application_shouldNotStart_whenDepositsAreOnWithoutCredentials() {
    context(true, "")
        .run(
            context ->
                assertThat(context)
                    .getFailure()
                    .rootCause()
                    .hasMessageContaining("DEPOSIT_PERCENT")
                    .hasMessageContaining("VNP_HASH_SECRET")
                    .hasMessageContaining("SEPAY_WEBHOOK_SECRET"));
  }

  @Test
  void application_shouldStart_whenDepositsAreOnAndOnlySepayIsSet() {
    context(true, "", "webhook-secret").run(context -> assertThat(context).hasNotFailed());
  }

  @Test
  void application_shouldStart_whenDepositsAreOnAndCredentialsAreSet() {
    context(true, "secret").run(context -> assertThat(context).hasNotFailed());
  }

  @Test
  void application_shouldStart_withoutCredentials_whenDepositsAreOff() {
    context(false, "").run(context -> assertThat(context).hasNotFailed());
  }

  private static ApplicationContextRunner context(boolean depositsEnabled, String secret) {
    return context(depositsEnabled, secret, "");
  }

  private static ApplicationContextRunner context(
      boolean depositsEnabled, String secret, String sepaySecret) {
    AppointmentDepositService deposits = mock(AppointmentDepositService.class);
    when(deposits.depositsEnabled()).thenReturn(depositsEnabled);
    String tmnCode = secret.isEmpty() ? "" : "TESTTMN1";
    return new ApplicationContextRunner()
        .withBean(AppointmentDepositService.class, () -> deposits)
        .withBean(
            VnpayProperties.class,
            () -> new VnpayProperties(tmnCode, secret, "p", "a", "r", "i", null, null))
        .withBean(
            SepayProperties.class, () -> new SepayProperties("0123456789", "MBBank", sepaySecret))
        .withUserConfiguration(DepositGatewayCheck.class);
  }
}

package com.se100.clinic.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;

/** Binds the real application.yml against an environment that holds only what each test sets. */
class VnpayPropertiesTest {

  @Test
  void applicationYml_shouldHaveNoDefaultCredentials() throws IOException {
    VnpayProperties properties = bind(new MockEnvironment());

    assertThat(properties.tmnCode()).isEmpty();
    assertThat(properties.hashSecret()).isEmpty();
    assertThat(properties.configured()).isFalse();
    assertThat(properties.payUrl()).isEqualTo("https://sandbox.vnpayment.vn/paymentv2/vpcpay.html");
    assertThat(properties.apiUrl())
        .isEqualTo("https://sandbox.vnpayment.vn/merchant_webapi/api/transaction");
    assertThat(properties.connectTimeout()).isEqualTo(Duration.ofSeconds(10));
    assertThat(properties.readTimeout()).isEqualTo(Duration.ofSeconds(30));
  }

  @Test
  void applicationYml_shouldReadEverySettingFromItsEnvironmentVariable() throws IOException {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("VNP_TMNCODE", "TESTTMN1")
            .withProperty("VNP_HASH_SECRET", "from-environment")
            .withProperty("VNP_URL", "https://pay.example")
            .withProperty("VNP_API_URL", "https://api.example")
            .withProperty("VNP_RETURN_URL", "https://web.example/return")
            .withProperty("VNP_SERVER_IP", "10.0.0.5");

    VnpayProperties properties = bind(environment);

    assertThat(properties)
        .isEqualTo(
            new VnpayProperties(
                "TESTTMN1",
                "from-environment",
                "https://pay.example",
                "https://api.example",
                "https://web.example/return",
                "10.0.0.5",
                Duration.ofSeconds(10),
                Duration.ofSeconds(30)));
    assertThat(properties.configured()).isTrue();
  }

  @Test
  void configured_shouldNeedBothCredentials() {
    assertThat(new VnpayProperties("TESTTMN1", " ", "p", "a", "r", "i", null, null).configured())
        .isFalse();
    assertThat(new VnpayProperties("", "secret", "p", "a", "r", "i", null, null).configured())
        .isFalse();
  }

  @Test
  void toString_shouldNotRevealTheSecret() {
    VnpayProperties properties =
        new VnpayProperties("TESTTMN1", "very-secret-value", "p", "a", "r", "i", null, null);

    assertThat(properties.toString()).contains("TESTTMN1").doesNotContain("very-secret-value");
  }

  private static VnpayProperties bind(MockEnvironment environment) throws IOException {
    new YamlPropertySourceLoader()
        .load("application", new ClassPathResource("application.yml"))
        .forEach(environment.getPropertySources()::addLast);
    return Binder.get(environment).bind("app.payment.vnpay", VnpayProperties.class).get();
  }
}

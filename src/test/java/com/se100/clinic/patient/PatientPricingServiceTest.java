package com.se100.clinic.patient;

import static org.assertj.core.api.Assertions.*;

import com.se100.clinic.patient.enums.PatientClass;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class PatientPricingServiceTest {
  @Test
  void discountAppliesOnlyToIndividualVipPriceAndPriorityUsesGreaterValue() {
    var policy = new PatientPricingService(new BigDecimal("12.5"), 100);
    assertThat(policy.individualPrice(PatientClass.VIP, new BigDecimal("123456")))
        .isEqualByComparingTo("108024.00");
    assertThat(policy.individualPrice(PatientClass.PERSONAL, new BigDecimal("123456")))
        .isEqualByComparingTo("123456");
    assertThat(policy.priority(PatientClass.VIP, 50)).isEqualTo(100);
    assertThat(policy.priority(PatientClass.VIP, 200)).isEqualTo(200);
    assertThat(policy.priority(PatientClass.COMPANY, 50)).isEqualTo(50);
  }

  @Test
  void invalidConfigurationFailsAtStartup() {
    assertThatThrownBy(() -> new PatientPricingService(new BigDecimal("101"), 100))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new PatientPricingService(BigDecimal.ZERO, -1))
        .isInstanceOf(IllegalArgumentException.class);
  }
}

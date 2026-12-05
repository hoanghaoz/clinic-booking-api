package com.se100.clinic.patient;

import com.se100.clinic.patient.enums.PatientClass;
import java.math.BigDecimal;
import java.math.RoundingMode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Server-owned PAT-06 policy. Contract pricing takes precedence over individual discounts. */
@Service
public class PatientPricingService {
  private final BigDecimal vipDiscountPercent;
  private final int vipPriority;

  public PatientPricingService(
      @Value("${app.patient-policy.vip-discount-percent:0}") BigDecimal vipDiscountPercent,
      @Value("${app.patient-policy.vip-priority:100}") int vipPriority) {
    if (vipDiscountPercent.signum() < 0
        || vipDiscountPercent.compareTo(new BigDecimal("100")) > 0
        || vipPriority < 0
        || vipPriority > 1000) {
      throw new IllegalArgumentException("Chính sách VIP không hợp lệ");
    }
    this.vipDiscountPercent = vipDiscountPercent;
    this.vipPriority = vipPriority;
  }

  public BigDecimal individualPrice(PatientClass patientClass, BigDecimal price) {
    return patientClass == PatientClass.VIP
        ? price
            .multiply(new BigDecimal("100").subtract(vipDiscountPercent))
            .divide(new BigDecimal("100"), 2, RoundingMode.HALF_UP)
        : price;
  }

  public int priority(PatientClass patientClass, int contractPriority) {
    return Math.max(patientClass == PatientClass.VIP ? vipPriority : 0, contractPriority);
  }
}

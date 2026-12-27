package com.se100.clinic.company;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public final class CompanyProgressDtos {
  private CompanyProgressDtos() {}

  public record Progress(
      UUID contractId,
      String contractCode,
      long registered,
      long scheduled,
      long completed,
      long notExamined,
      BigDecimal contractValue,
      BigDecimal invoicedAmount,
      BigDecimal paidAmount,
      Instant generatedAt) {}

  public record MemberProgress(
      UUID patientId, String employeeCode, String fullName, boolean scheduled, boolean completed) {}
}

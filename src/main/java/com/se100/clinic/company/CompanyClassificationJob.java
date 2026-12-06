package com.se100.clinic.company;

import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** One transaction/lock per patient, so this job never locks an entire employee list. */
@Component
@RequiredArgsConstructor
class CompanyClassificationJob {
  private final CompanyBookingPolicyService policy;

  @Scheduled(cron = "${app.company.classification-cron:0 5 0 * * *}", zone = "${app.timezone}")
  void refresh() {
    policy.enrolledPatientIds().forEach(policy::refreshPatientClass);
  }
}

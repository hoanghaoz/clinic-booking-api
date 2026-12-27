package com.se100.clinic.doctor;

import com.se100.clinic.auth.AccountRoleChanging;
import com.se100.clinic.auth.enums.UserRole;
import com.se100.clinic.shared.error.ConflictException;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Keeps the account behind a doctor profile a doctor's: patients can still book that doctor. */
@Component
@RequiredArgsConstructor
class DoctorAccountGuard {
  private final DoctorRepository doctors;

  @EventListener
  void on(AccountRoleChanging change) {
    if (change.from() == UserRole.DOCTOR && doctors.existsByUserId(change.userId())) {
      throw new ConflictException(
          DoctorErrorCode.DOCTOR_ACCOUNT_IN_USE,
          "Tài khoản đang gắn hồ sơ bác sĩ, không thể đổi vai trò");
    }
  }
}

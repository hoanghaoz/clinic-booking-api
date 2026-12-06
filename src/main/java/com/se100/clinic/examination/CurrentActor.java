package com.se100.clinic.examination;

import com.se100.clinic.auth.AuthenticatedUserService;
import com.se100.clinic.doctor.DoctorSchedulingService;
import com.se100.clinic.employee.StaffService;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.CommonErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/** Turns the logged-in user into the doctor or staff profile the services work with. */
@Component
@RequiredArgsConstructor
class CurrentActor {

  /** The logged-in doctor: the user id (for the patient module) and the doctor id. */
  record Doctor(Long userId, Long doctorId) {}

  private final AuthenticatedUserService users;
  private final DoctorSchedulingService doctors;
  private final StaffService staff;

  Doctor doctor(Authentication authentication) {
    Long userId = userId(authentication);
    Long doctorId =
        doctors
            .doctorIdForUser(userId)
            .orElseThrow(
                () ->
                    new BusinessException(
                        ExaminationErrorCode.VISIT_DOCTOR_PROFILE_NOT_FOUND,
                        "Tài khoản chưa liên kết với hồ sơ bác sĩ"));
    return new Doctor(userId, doctorId);
  }

  /** The working staff profile of the logged-in user (function room staff). */
  Long staffId(Authentication authentication) {
    return staff
        .findWorkingStaffIdByUserId(userId(authentication))
        .orElseThrow(
            () ->
                new BusinessException(
                    ExaminationErrorCode.RESULT_NOT_PERMITTED,
                    "Tài khoản chưa liên kết với hồ sơ nhân viên y tế đang làm việc"));
  }

  static boolean isDoctor(Authentication authentication) {
    return authentication.getAuthorities().stream()
        .anyMatch(authority -> "ROLE_DOCTOR".equals(authority.getAuthority()));
  }

  private Long userId(Authentication authentication) {
    if (authentication == null) {
      throw new BusinessException(CommonErrorCode.AUTH_REQUIRED, "Cần đăng nhập");
    }
    return users
        .userIdForPrincipal(authentication.getName())
        .orElseThrow(() -> new BusinessException(CommonErrorCode.AUTH_REQUIRED, "Cần đăng nhập"));
  }
}

package com.se100.clinic.payment;

import com.se100.clinic.employee.StaffService;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.CommonErrorCode;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Who may work on an appointment at the desk: a working staff member assigned to its clinic. */
@Component
@RequiredArgsConstructor
class DeskAccess {
  private final StaffService staff;

  /** The staff id of the account, or FORBIDDEN when it is not assigned at the clinic. */
  Long requireStaffAt(UUID userPublicId, Long clinicId) {
    return staff
        .findWorkingStaffIdAssignedToClinic(userPublicId, clinicId)
        .orElseThrow(
            () ->
                new BusinessException(
                    CommonErrorCode.FORBIDDEN, "Bạn không được phân công tại cơ sở này"));
  }
}

package com.se100.clinic.employee;

import com.se100.clinic.employee.enums.EmployeeStatus;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** <b>PUBLIC</b> — the entry point other modules use to resolve clinic staff members. */
@Service
public class StaffService {

  private final StaffRepository staffRepository;

  StaffService(StaffRepository staffRepository) {
    this.staffRepository = staffRepository;
  }

  /**
   * The id of the staff member behind a login account, only while they are WORKING. Empty for
   * non-staff accounts and for staff who stopped working.
   */
  @Transactional(readOnly = true)
  public Optional<Long> findWorkingStaffIdByUserId(Long userId) {
    return staffRepository.findByUserIdAndStatus(userId, EmployeeStatus.WORKING).map(Staff::getId);
  }

  /** The name of a staff member, for documents that say who did something. */
  @Transactional(readOnly = true)
  public Optional<String> nameOf(Long staffId) {
    return staffRepository.findById(staffId).map(Staff::getName);
  }

  /**
   * The id of the staff member behind a login account, given the account's public id (the subject
   * of its token). Present only while the account is active and the staff member is WORKING and
   * assigned to the clinic. Empty otherwise: the caller cannot tell which of these failed.
   */
  @Transactional(readOnly = true)
  public Optional<Long> findWorkingStaffIdAssignedToClinic(UUID userPublicId, Long clinicId) {
    return staffRepository.findStaffIdAssignedToClinic(userPublicId, clinicId);
  }
}

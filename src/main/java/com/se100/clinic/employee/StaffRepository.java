package com.se100.clinic.employee;

import com.se100.clinic.employee.enums.EmployeeStatus;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** package-private — only {@link StaffService} uses it. */
interface StaffRepository extends JpaRepository<Staff, Long> {

  Optional<Staff> findByUserIdAndStatus(Long userId, EmployeeStatus status);

  /**
   * The id of the staff member behind the account with this public id, when the account is active
   * and the staff member works, and is assigned, at the clinic. One query, so the caller does not
   * look the account up first. It reads {@code users} by name because a staff member holds only the
   * account's numeric id, not a mapped relationship.
   */
  @Query(
      value =
          """
          select s.id from staffs s
            join users u on u.id = s.user_id
            join clinic_staffs c on c.staff_id = s.id
          where u.public_id = :userPublicId and u.status = 'ACTIVE'
            and s.status = 'WORKING' and c.clinic_id = :clinicId
          """,
      nativeQuery = true)
  Optional<Long> findStaffIdAssignedToClinic(UUID userPublicId, Long clinicId);
}

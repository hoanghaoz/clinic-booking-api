package com.se100.clinic.employee;

import com.se100.clinic.employee.enums.EmployeeStatus;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** package-private — only {@link StaffService} uses it. */
interface StaffRepository extends JpaRepository<Staff, Long> {

  Optional<Staff> findByUserIdAndStatus(Long userId, EmployeeStatus status);

  Optional<Staff> findByPublicId(UUID publicId);

  boolean existsByUserId(Long userId);

  @Query("select s.userId from Staff s")
  List<Long> findLinkedUserIds();

  /**
   * @param keyword a lower-case LIKE pattern matched against the name
   */
  @Query(
      """
      select s from Staff s
      where lower(s.name) like :keyword escape '\\'
        and (:status is null or s.status = :status)
        and (:clinicId is null or exists
          (select c.id from ClinicStaff c where c.staff = s and c.id.clinicId = :clinicId))
      """)
  Page<Staff> search(String keyword, EmployeeStatus status, Long clinicId, Pageable pageable);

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

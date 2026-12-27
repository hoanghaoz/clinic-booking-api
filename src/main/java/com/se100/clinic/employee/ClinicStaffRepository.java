package com.se100.clinic.employee;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/** package-private — only {@link StaffAdminService} uses it. */
interface ClinicStaffRepository extends JpaRepository<ClinicStaff, ClinicStaffId> {

  List<ClinicStaff> findByIdStaffIdIn(Collection<Long> staffIds);
}

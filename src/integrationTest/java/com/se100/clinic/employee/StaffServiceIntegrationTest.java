package com.se100.clinic.employee;

import static org.assertj.core.api.Assertions.assertThat;

import com.se100.clinic.AbstractIntegrationTest;
import com.se100.clinic.ScheduleTestData;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class StaffServiceIntegrationTest extends AbstractIntegrationTest {

  @Autowired private StaffService staffService;
  @Autowired private JdbcTemplate jdbc;

  @Test
  void findWorkingStaffIdAssignedToClinic_shouldReturnStaffId_onlyForAssignedClinic() {
    String suffix = UUID.randomUUID().toString().substring(0, 8);
    long clinic = insertClinic("A" + suffix);
    long otherClinic = insertClinic("B" + suffix);
    long user = ScheduleTestData.user(jdbc, "staff_" + suffix, "password-1", "MEDICAL_STAFF");
    long staff = insertStaff(user, "WORKING");
    jdbc.update("insert into clinic_staffs (clinic_id, staff_id) values (?, ?)", clinic, staff);
    UUID account = publicIdOf(user);

    assertThat(staffService.findWorkingStaffIdAssignedToClinic(account, clinic)).contains(staff);
    assertThat(staffService.findWorkingStaffIdAssignedToClinic(account, otherClinic)).isEmpty();
  }

  @Test
  void findWorkingStaffIdAssignedToClinic_shouldReturnEmpty_whenStaffNotWorking() {
    String suffix = UUID.randomUUID().toString().substring(0, 8);
    long clinic = insertClinic("C" + suffix);
    long user = ScheduleTestData.user(jdbc, "left_" + suffix, "password-1", "MEDICAL_STAFF");
    long staff = insertStaff(user, "NOT_WORKING");
    jdbc.update("insert into clinic_staffs (clinic_id, staff_id) values (?, ?)", clinic, staff);

    assertThat(staffService.findWorkingStaffIdAssignedToClinic(publicIdOf(user), clinic)).isEmpty();
  }

  @Test
  void findWorkingStaffIdAssignedToClinic_shouldReturnEmpty_whenAccountDisabled() {
    String suffix = UUID.randomUUID().toString().substring(0, 8);
    long clinic = insertClinic("D" + suffix);
    long user = ScheduleTestData.user(jdbc, "off_" + suffix, "password-1", "MEDICAL_STAFF");
    long staff = insertStaff(user, "WORKING");
    jdbc.update("insert into clinic_staffs (clinic_id, staff_id) values (?, ?)", clinic, staff);
    jdbc.update("update users set status = 'DISABLED' where id = ?", user);

    assertThat(staffService.findWorkingStaffIdAssignedToClinic(publicIdOf(user), clinic)).isEmpty();
  }

  @Test
  void findWorkingStaffIdAssignedToClinic_shouldReturnEmpty_forUnknownAccount() {
    assertThat(staffService.findWorkingStaffIdAssignedToClinic(UUID.randomUUID(), 1L)).isEmpty();
  }

  private long insertClinic(String code) {
    return jdbc.queryForObject(
        """
        insert into clinics (public_id, code, name, address, phone_number, status)
        values (?, ?, 'Test clinic', 'Test address', '0900000000', 'OPENING') returning id
        """,
        Long.class,
        UUID.randomUUID(),
        "CL_" + code);
  }

  private long insertStaff(long userId, String status) {
    return jdbc.queryForObject(
        "insert into staffs (public_id, user_id, name, status) values (?, ?, 'Staff', ?)"
            + " returning id",
        Long.class,
        UUID.randomUUID(),
        userId,
        status);
  }

  private UUID publicIdOf(long userId) {
    return jdbc.queryForObject("select public_id from users where id = ?", UUID.class, userId);
  }
}

package com.se100.clinic;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/** Complete FK-valid fixtures, isolated by generated identifiers for the shared test database. */
public record ScheduleTestData(
    JdbcTemplate jdbc,
    long clinicId,
    long roomId,
    long secondRoomId,
    long doctorId,
    long secondDoctorId,
    long specialtyId,
    long patientId,
    String doctorUsername,
    String password) {
  public static ScheduleTestData create(JdbcTemplate jdbc) {
    String suffix = UUID.randomUUID().toString().substring(0, 8);
    String password = "schedule-test-password";
    String username = "doctor_" + suffix;
    long user = user(jdbc, username, password, "DOCTOR");
    long otherUser = user(jdbc, "other_" + suffix, password, "DOCTOR");
    long specialty =
        jdbc.queryForObject(
            "insert into specialties (code, name) values (?, ?) returning id",
            Long.class,
            "SP_" + suffix,
            "Specialty " + suffix);
    long clinic =
        jdbc.queryForObject(
            """
        insert into clinics (public_id, code, name, address, phone_number, status)
        values (?, ?, 'Test clinic', 'Test address', '0900000000', 'OPENING') returning id
        """,
            Long.class,
            UUID.randomUUID(),
            "CL_" + suffix);
    long room = room(jdbc, clinic, "R1");
    long otherRoom = room(jdbc, clinic, "R2");
    long doctor = doctor(jdbc, user, specialty);
    long otherDoctor = doctor(jdbc, otherUser, specialty);
    long patient =
        jdbc.queryForObject(
            """
        insert into patients (public_id, full_name, date_of_birth, gender, identity_type,
          identity_number, identity_issuer, phone, address)
        values (?, 'Test patient', '2000-01-01', 'MALE', 'CCCD', ?, 'VN', '0900000000', 'Test address') returning id
        """,
            Long.class,
            UUID.randomUUID(),
            suffix);
    return new ScheduleTestData(
        jdbc, clinic, room, otherRoom, doctor, otherDoctor, specialty, patient, username, password);
  }

  /** An active corporate contract with this patient enrolled at the given package price. */
  public CorporateMember corporateMember(String agreedPrice) {
    String suffix = UUID.randomUUID().toString().substring(0, 8);
    long admin = user(jdbc, "corp_admin_" + suffix, password, "ADMIN");
    UUID companyPublicId = UUID.randomUUID();
    long company =
        jdbc.queryForObject(
            "insert into companies (public_id, code, name, tax_code, address)"
                + " values (?, ?, 'Công ty mẫu', ?, '1 Xa lộ Hà Nội') returning id",
            Long.class,
            companyPublicId,
            "C_" + suffix,
            "TAX" + suffix);
    UUID contractPublicId = UUID.randomUUID();
    long contract =
        jdbc.queryForObject(
            "insert into corporate_contracts (public_id, company_id, code, starts_on, ends_on,"
                + " status, created_by_user_id) values (?, ?, ?, current_date - 30,"
                + " current_date + 90, 'ACTIVE', ?) returning id",
            Long.class,
            contractPublicId,
            company,
            "HD_" + suffix,
            admin);
    long product =
        jdbc.queryForObject(
            "insert into medical_packages (public_id, code, name) values (?, ?, 'Gói mẫu')"
                + " returning id",
            Long.class,
            UUID.randomUUID(),
            "PK_" + suffix);
    long version =
        jdbc.queryForObject(
            "insert into package_versions (package_id, version, code, name, unit_price, class,"
                + " status, consultation_minutes, effective_from) values (?, 'v1', ?, 'Gói mẫu',"
                + " 500000, 'STANDARD', 'OPENING', 20, now()) returning id",
            Long.class,
            product,
            "PK_" + suffix + "_V1");
    long item =
        jdbc.queryForObject(
            "insert into contract_packages (contract_id, package_version_id, agreed_price)"
                + " values (?, ?, ?) returning id",
            Long.class,
            contract,
            version,
            new java.math.BigDecimal(agreedPrice));
    long member =
        jdbc.queryForObject(
            "insert into contract_members (contract_package_id, patient_id, employee_code,"
                + " uploaded_by_user_id) values (?, ?, 'NV1', ?) returning id",
            Long.class,
            item,
            patientId,
            admin);
    return new CorporateMember(member, company, contract, companyPublicId, contractPublicId);
  }

  public record CorporateMember(
      long id, long companyId, long contractId, UUID companyPublicId, UUID contractPublicId) {}

  public static long user(JdbcTemplate jdbc, String username, String password, String role) {
    return jdbc.queryForObject(
        """
        insert into users (public_id, username, email, password_hashed, role, status, email_verified_at)
        values (?, ?, ?, ?, ?, 'ACTIVE', now()) returning id
        """,
        Long.class,
        UUID.randomUUID(),
        username,
        username + "@test.invalid",
        new BCryptPasswordEncoder().encode(password),
        role);
  }

  private static long room(JdbcTemplate jdbc, long clinic, String code) {
    return jdbc.queryForObject(
        """
        insert into rooms (public_id, clinic_id, code, name, status)
        values (?, ?, ?, 'Test room', 'OPENING') returning id
        """,
        Long.class,
        UUID.randomUUID(),
        clinic,
        code);
  }

  private static long doctor(JdbcTemplate jdbc, long user, long specialty) {
    long doctor =
        jdbc.queryForObject(
            """
        insert into doctors (public_id, user_id, code, name, degree, status)
        values (?, ?, ?, 'Test doctor', 'MD', 'WORKING') returning id
        """,
            Long.class,
            UUID.randomUUID(),
            user,
            "BS_" + UUID.randomUUID().toString().substring(0, 20));
    jdbc.update(
        "insert into doctor_specialities (doctor_id, specialty_id) values (?, ?)",
        doctor,
        specialty);
    return doctor;
  }

  public LocalDate workDate() {
    return LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).plusDays(7);
  }

  public Instant start() {
    return workDate().atTime(8, 0).atZone(ZoneId.of("Asia/Ho_Chi_Minh")).toInstant();
  }

  public long schedule(
      long doctor, long room, String shift, Instant start, Instant end, String status) {
    return jdbc.queryForObject(
        """
        insert into doctor_schedules (public_id, doctor_id, specialty_id, room_id, shift_id,
          work_date, start_at, end_at, status, general_capacity, specialist_capacity)
        values (?, ?, ?, ?, (select id from shifts where code = ?), ?, ?, ?, ?, 12, 8) returning id
        """,
        Long.class,
        UUID.randomUUID(),
        doctor,
        specialtyId,
        room,
        shift,
        workDate(),
        Timestamp.from(start),
        Timestamp.from(end),
        status);
  }

  public long appointment(long scheduleId, Instant start, int durationMinutes, String status) {
    return jdbc.queryForObject(
        """
        insert into appointments (public_id, code, patient_id, schedule_id, start_at, end_at,
          status, price_snapshot, cancellation_policy_snapshot, hold_expires_at)
        values (?, ?, ?, ?, ?, ?, ?, 100000, '{}', ?) returning id
        """,
        Long.class,
        UUID.randomUUID(),
        "AP_" + UUID.randomUUID().toString().substring(0, 20),
        patientId,
        scheduleId,
        Timestamp.from(start),
        Timestamp.from(start.plusSeconds(durationMinutes * 60L)),
        status,
        status.equals("HELD") ? Timestamp.from(Instant.now().plusSeconds(900)) : null);
  }
}

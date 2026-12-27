package com.se100.clinic.company;

import static org.assertj.core.api.Assertions.*;

import com.se100.clinic.AbstractIntegrationTest;
import com.se100.clinic.ScheduleTestData;
import com.se100.clinic.auth.JwtTokenService;
import com.se100.clinic.auth.enums.UserRole;
import com.se100.clinic.company.CompanyDtos.*;
import com.se100.clinic.company.enums.*;
import com.se100.clinic.patient.PatientDtos.PatientCreateRequest;
import com.se100.clinic.patient.PatientService;
import com.se100.clinic.patient.enums.*;
import com.se100.clinic.schedule.ScheduleDtos.*;
import com.se100.clinic.schedule.ScheduleService;
import com.se100.clinic.shared.error.BusinessException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(
    properties = {
      "app.security.jwt.enabled=true",
      "app.security.jwt.secret=test-only-random-key-0123456789-abcdef",
      "app.company.classification-cron=-",
      "spring.rabbitmq.listener.simple.auto-startup=false",
      "spring.rabbitmq.listener.direct.auto-startup=false"
    })
class CompanyIntegrationTest extends AbstractIntegrationTest {
  @Autowired JdbcTemplate jdbc;
  @Autowired JwtTokenService jwt;
  @Autowired CompanyService companies;
  @Autowired CompanySchedulingService scheduling;
  @Autowired CompanyBookingPolicyService policy;
  @Autowired PatientService patients;
  @Autowired ScheduleService schedules;

  @Test
  void authorizationCrudValidationAndPaginationWorkOverHttp() {
    var f = fixture(2);
    String path = "/api/v1/companies/" + f.company.publicId();
    assertThat(http(HttpMethod.GET, path, null, null).getStatusCode().value()).isEqualTo(401);
    for (String role : List.of("PATIENT", "DOCTOR", "MEDICAL_STAFF")) {
      assertThat(http(HttpMethod.GET, path, token(user(role)), null).getStatusCode().value())
          .isEqualTo(403);
    }
    assertThat(http(HttpMethod.GET, path, token(user("COMPANY")), null).getStatusCode().value())
        .isEqualTo(403);
    var own = http(HttpMethod.GET, path, token(f.hr.userId()), null);
    assertThat(own.getStatusCode().value()).isEqualTo(200);
    assertThat(own.getHeaders().getCacheControl()).contains("no-store");
    var listed = http(HttpMethod.GET, "/api/v1/companies?size=1", token(f.hr.userId()), null);
    assertThat(listed.getStatusCode().value()).isEqualTo(200);
    assertThat((List<?>) listed.getBody().get("data")).hasSize(1);
    assertThat(listed.getBody()).containsKey("meta");
    assertThat(
            http(HttpMethod.GET, "/api/v1/companies?page=0", token(f.hr.userId()), null)
                .getStatusCode()
                .value())
        .isEqualTo(400);
    assertThat(
            http(
                    HttpMethod.POST,
                    "/api/v1/companies",
                    token(f.hr.userId()),
                    new CompanyRequest(
                        "NOPE",
                        "No permission",
                        "123",
                        "addr",
                        null,
                        null,
                        null,
                        CompanyStatus.ACTIVE))
                .getStatusCode()
                .value())
        .isEqualTo(403);
    assertThat(
            http(
                    HttpMethod.POST,
                    "/api/v1/companies",
                    token(f.admin.userId()),
                    Map.of("name", "missing fields"))
                .getStatusCode()
                .value())
        .isEqualTo(400);
    var template =
        restTemplate.exchange(
            "/api/v1/companies/employee-import-template",
            HttpMethod.GET,
            new HttpEntity<>(headers(token(f.hr.userId()))),
            String.class);
    assertThat(template.getStatusCode().value()).isEqualTo(200);
    assertThat(template.getBody()).contains("employeeCode,fullName,dateOfBirth");
    companies.representative(
        f.company.publicId(), new RepresentativeRequest(principal(f.hr.userId()), false), f.admin);
    assertThat(http(HttpMethod.GET, path, token(f.hr.userId()), null).getStatusCode().value())
        .isEqualTo(403);
  }

  @Test
  void importReusesProfilesIsIdempotentAndRollsBackWholeListOnErrors() {
    var f = fixture(3);
    EmployeeRow first = employee("E1");
    var imported = enroll(f, List.of(first));
    assertThat(imported.created()).isOne();
    UUID patient = imported.members().getFirst().patientPublicId();
    var again = enroll(f, List.of(first));
    assertThat(again.created()).isZero();
    assertThat(again.unchanged()).isOne();
    assertThat(again.members().getFirst().patientPublicId()).isEqualTo(patient);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from patients where public_id = ?", Integer.class, patient))
        .isOne();
    EmployeeRow good = employee("E2");
    EmployeeRow bad =
        new EmployeeRow(
            "E3",
            new PatientCreateRequest(
                "Future",
                LocalDate.now().plusYears(1),
                Gender.MALE,
                "0901234567",
                null,
                "addr",
                IdentityType.CCCD,
                "079123456789",
                "VN"));
    assertThatThrownBy(() -> enroll(f, List.of(good, bad))).isInstanceOf(BusinessException.class);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from patients where identity_number = ?",
                Integer.class,
                good.patient().identityNumber()))
        .isZero();
    assertThat(
            jdbc.queryForObject(
                "select count(*) from contract_members where contract_package_id = ?",
                Integer.class,
                f.item.id()))
        .isOne();
    assertThatThrownBy(() -> enroll(f, List.of(new EmployeeRow("OTHER", first.patient()))))
        .isInstanceOfSatisfying(
            BusinessException.class,
            e -> assertThat(e.getErrorCode()).isEqualTo(CompanyErrorCode.CONTRACT_MEMBER_CONFLICT));
  }

  @Test
  void simultaneousImportsCannotExceedCapacityOrDuplicatePatient() throws Exception {
    var f = fixture(1);
    var results =
        race(
            () -> enrollStatus(f, List.of(employee("E1"))),
            () -> enrollStatus(f, List.of(employee("E2"))));
    assertThat(results).containsExactlyInAnyOrder(200, 409);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from contract_members where contract_package_id = ?",
                Integer.class,
                f.item.id()))
        .isOne();
    var other = fixture(1);
    var same = employee("SAME");
    assertThat(
            race(
                () -> enrollStatus(other, List.of(same)), () -> enrollStatus(other, List.of(same))))
        .containsOnly(200);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from contract_members where contract_package_id = ?",
                Integer.class,
                other.item.id()))
        .isOne();
  }

  @Test
  void httpImportQuoteAvailabilityAndBatchSchedulingFormACompleteWorkflow() {
    var f = fixture(2);
    var row = employee("HTTP");
    String token = token(f.hr.userId());
    String base =
        "/api/v1/companies/"
            + f.company.publicId()
            + "/contracts/"
            + f.contract.publicId()
            + "/packages/"
            + f.item.id();
    var imported = http(HttpMethod.POST, base + "/members", token, new ImportRequest(List.of(row)));
    assertThat(imported.getStatusCode().value()).isEqualTo(200);
    Map<?, ?> data = (Map<?, ?>) imported.getBody().get("data");
    Map<?, ?> member = (Map<?, ?>) ((List<?>) data.get("members")).getFirst();
    Long memberId = ((Number) member.get("id")).longValue();
    assertThat(
            member.containsKey("identityNumber")
                || member.containsKey("contactEmail")
                || member.containsKey("phone"))
        .isFalse();
    var quote = http(HttpMethod.GET, base + "/members/" + memberId + "/quote", token, null);
    assertThat(quote.getStatusCode().value()).isEqualTo(200);
    assertThat(((Number) ((Map<?, ?>) quote.getBody().get("data")).get("price")).intValue())
        .isEqualTo(90000);
    var schedule = morning(f, LocalDate.now(zone()).plusDays(2), 12, 8);
    var availability =
        http(
            HttpMethod.GET,
            base
                + "/members/"
                + memberId
                + "/availability?fromDate="
                + schedule.workDate()
                + "&toDate="
                + schedule.workDate(),
            token,
            null);
    assertThat(availability.getStatusCode().value()).isEqualTo(200);
    assertThat((List<?>) availability.getBody().get("data")).hasSize(1);
    assertThat(
            http(
                    HttpMethod.GET,
                    base
                        + "/members/"
                        + memberId
                        + "/availability?fromDate="
                        + schedule.workDate()
                        + "&toDate="
                        + schedule.workDate().minusDays(1),
                    token,
                    null)
                .getStatusCode()
                .value())
        .isEqualTo(400);
    var booked =
        http(
            HttpMethod.POST,
            base + "/schedule",
            token,
            new BatchScheduleRequest(
                List.of(new ScheduleRow(memberId, request(schedule, schedule.startAt())))));
    assertThat(booked.getStatusCode().value()).isEqualTo(200);
    assertThat(((Map<?, ?>) ((List<?>) booked.getBody().get("data")).getFirst()).get("ticket"))
        .isNotNull();

    // Invalid CSV rows report their index over the real multipart endpoint and write nothing.
    org.springframework.util.MultiValueMap<String, Object> parts =
        new org.springframework.util.LinkedMultiValueMap<>();
    parts.add(
        "file",
        new org.springframework.core.io.ByteArrayResource(
            (String.join(",", CompanyCsv.HEADER)
                    + "\nINVALID,bad,bad,MALE,invalid,,,CCCD,private-number,VN\n")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8)) {
          @Override
          public String getFilename() {
            return "employees.csv";
          }
        });
    HttpHeaders headers = headers(token);
    headers.setContentType(MediaType.MULTIPART_FORM_DATA);
    var invalid =
        restTemplate.exchange(
            base + "/members/import",
            HttpMethod.POST,
            new HttpEntity<>(parts, headers),
            new ParameterizedTypeReference<Map<String, Object>>() {});
    assertThat(invalid.getStatusCode().value()).isEqualTo(400);
    assertThat(invalid.getBody().get("code")).isEqualTo("CORPORATE_IMPORT_INVALID");
    assertThat(invalid.getBody().toString())
        .contains("employees[0]")
        .doesNotContain("private-number");
  }

  @Test
  void excelTemplateKeepsPhoneAndIdentityColumnsAsText() throws Exception {
    var f = fixture(1);
    var response =
        restTemplate.exchange(
            "/api/v1/companies/employee-import-template?format=xlsx",
            HttpMethod.GET,
            new HttpEntity<>(headers(token(f.hr.userId()))),
            byte[].class);
    assertThat(response.getStatusCode().value()).isEqualTo(200);
    try (var book = new XSSFWorkbook(new ByteArrayInputStream(response.getBody()))) {
      var sheet = book.getSheetAt(0);
      for (int column = 0; column < CompanyCsv.HEADER.size(); column++) {
        assertThat(sheet.getRow(0).getCell(column).getStringCellValue())
            .isEqualTo(CompanyCsv.HEADER.get(column));
      }
      for (String text : List.of("phone", "identityNumber")) {
        int column = CompanyCsv.HEADER.indexOf(text);
        assertThat(sheet.getColumnStyle(column).getDataFormatString()).isEqualTo("@");
      }
    }
  }

  @Test
  void excelUploadEnrolsEmployeesWithDateCellsOrVietnameseDates() throws Exception {
    var f = fixture(3);
    var byDate = employee("X1");
    var byText = employee("X2");

    var response =
        upload(
            f,
            workbook(
                (book, sheet) -> {
                  var first = row(sheet, 1, byDate);
                  var style = book.createCellStyle();
                  style.setDataFormat((short) 14);
                  first.getCell(2).setCellValue(byDate.patient().dateOfBirth());
                  first.getCell(2).setCellStyle(style);
                  row(sheet, 2, byText).getCell(2).setCellValue("01/01/1990");
                }));

    assertThat(response.getStatusCode().value()).isEqualTo(200);
    assertThat(((Map<?, ?>) response.getBody().get("data")).get("created")).isEqualTo(2);
    assertThat(
            jdbc.queryForList(
                "select date_of_birth::text from patients where identity_number in (?, ?)",
                String.class,
                byDate.patient().identityNumber(),
                byText.patient().identityNumber()))
        .containsExactly("1990-01-01", "1990-01-01");
  }

  @Test
  void excelUploadRefusesNumbersThatLostTheirLeadingZero() throws Exception {
    var f = fixture(2);
    var employee = employee("X3");

    var response =
        upload(
            f,
            workbook((book, sheet) -> row(sheet, 1, employee).getCell(4).setCellValue(901234567d)));

    assertThat(response.getStatusCode().value()).isEqualTo(400);
    assertThat(response.getBody().toString()).contains("employees[0].patient.phone", "Text");
    assertThat(
            jdbc.queryForObject(
                "select count(*) from contract_members where contract_package_id = ?",
                Integer.class,
                f.item.id()))
        .isZero();
  }

  @Test
  void uploadingTheListAgainUpdatesContactDetailsOnly() {
    var f = fixture(2);
    var original = employee("U1");
    enroll(f, List.of(original));

    var again = enroll(f, List.of(withContact(original, "0987654321", "new@test.invalid", "Mới")));

    assertThat(again.updated()).isOne();
    assertThat(again.unchanged()).isOne();
    assertThat(again.keptOwnAccount()).isEmpty();
    assertThat(contactOf(original)).containsExactly("0987654321", "new@test.invalid", "Mới");

    // A blank email in the file does not erase the one already stored.
    var blank = enroll(f, List.of(withContact(original, "0987654321", null, "Mới")));
    assertThat(blank.updated()).isZero();
    assertThat(contactOf(original)).containsExactly("0987654321", "new@test.invalid", "Mới");
  }

  @Test
  void uploadingLeavesAloneProfilesTheCompanyDoesNotMaintain() {
    var first = fixture(2);
    var employee = employee("U2");
    enroll(first, List.of(employee));
    var changed = withContact(employee, "0911111111", "x@test.invalid", "Khác");

    // Another company listing the same person for the first time changes nothing.
    var second = fixture(2);
    assertThat(enroll(second, List.of(changed)).updated()).isZero();
    assertThat(contactOf(employee)).containsExactly("0901234567", null, "addr");

    // A person with their own account keeps their own details, and HR is told which rows.
    jdbc.update(
        "update patients set user_id = ? where identity_number = ?",
        user("PATIENT"),
        employee.patient().identityNumber());
    var again = enroll(first, List.of(changed));
    assertThat(again.updated()).isZero();
    assertThat(again.keptOwnAccount()).containsExactly("U2");
    assertThat(contactOf(employee)).containsExactly("0901234567", null, "addr");
  }

  private static EmployeeRow withContact(
      EmployeeRow row, String phone, String email, String address) {
    var p = row.patient();
    return new EmployeeRow(
        row.employeeCode(),
        new PatientCreateRequest(
            p.fullName(),
            p.dateOfBirth(),
            p.gender(),
            phone,
            email,
            address,
            p.identityType(),
            p.identityNumber(),
            p.identityIssuer()));
  }

  private List<String> contactOf(EmployeeRow row) {
    var found =
        jdbc.queryForMap(
            "select phone, contact_email, address from patients where identity_number = ?",
            row.patient().identityNumber());
    return Arrays.asList(
        (String) found.get("phone"),
        (String) found.get("contact_email"),
        (String) found.get("address"));
  }

  private interface SheetFill {
    void fill(XSSFWorkbook book, XSSFSheet sheet);
  }

  private static byte[] workbook(SheetFill fill) throws IOException {
    try (var book = new XSSFWorkbook();
        var out = new ByteArrayOutputStream()) {
      var sheet = book.createSheet("Nhân viên");
      var header = sheet.createRow(0);
      for (int column = 0; column < CompanyCsv.HEADER.size(); column++) {
        header.createCell(column).setCellValue(CompanyCsv.HEADER.get(column));
      }
      fill.fill(book, sheet);
      book.write(out);
      return out.toByteArray();
    }
  }

  private static XSSFRow row(XSSFSheet sheet, int index, EmployeeRow employee) {
    var p = employee.patient();
    var values =
        List.of(
            employee.employeeCode(),
            p.fullName(),
            p.dateOfBirth().toString(),
            p.gender().name(),
            p.phone(),
            "",
            p.address(),
            p.identityType().name(),
            p.identityNumber(),
            p.identityIssuer());
    var row = sheet.createRow(index);
    for (int column = 0; column < values.size(); column++) {
      row.createCell(column).setCellValue(values.get(column));
    }
    return row;
  }

  private ResponseEntity<Map<String, Object>> upload(Fixture f, byte[] file) {
    org.springframework.util.MultiValueMap<String, Object> parts =
        new org.springframework.util.LinkedMultiValueMap<>();
    parts.add(
        "file",
        new org.springframework.core.io.ByteArrayResource(file) {
          @Override
          public String getFilename() {
            return "employees.xlsx";
          }
        });
    HttpHeaders headers = headers(token(f.hr.userId()));
    headers.setContentType(MediaType.MULTIPART_FORM_DATA);
    return restTemplate.exchange(
        "/api/v1/companies/"
            + f.company.publicId()
            + "/contracts/"
            + f.contract.publicId()
            + "/packages/"
            + f.item.id()
            + "/members/import",
        HttpMethod.POST,
        new HttpEntity<>(parts, headers),
        new ParameterizedTypeReference<>() {});
  }

  @Test
  void corporateBookingPinsPriceVersionPriorityAndUsesExistingSlotRules() throws Exception {
    var f = fixture(4);
    var imported = enroll(f, List.of(employee("E1"), employee("E2"), employee("E3")));
    var first = imported.members().get(0);
    var second = imported.members().get(1);
    // Corporate dates beyond the personal 30-day limit are accepted.
    var schedule = morning(f, LocalDate.now(zone()).plusDays(45), 12, 8);
    ScheduleRequest request = request(schedule, schedule.startAt());
    var booked =
        companies.schedule(
            f.company.publicId(), f.contract.publicId(), f.item.id(), first.id(), request, f.hr);
    assertThat(booked.price()).isEqualByComparingTo("90000");
    assertThat(booked.depositRequired()).isEqualByComparingTo("10000");
    assertThat(
            jdbc.queryForObject(
                "select source from appointments where public_id = ?",
                String.class,
                booked.publicId()))
        .isEqualTo("COMPANY");
    assertThat(
            jdbc.queryForObject(
                "select booking_priority from appointments where public_id = ?",
                Integer.class,
                booked.publicId()))
        .isEqualTo(150);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from appointment_slots s join appointments a on a.id=s.appointment_id where a.public_id=? and s.released_at is null",
                Integer.class,
                booked.publicId()))
        .isEqualTo(3);
    assertThat(
            companies
                .schedule(
                    f.company.publicId(),
                    f.contract.publicId(),
                    f.item.id(),
                    first.id(),
                    request,
                    f.hr)
                .publicId())
        .isEqualTo(booked.publicId());
    assertThatThrownBy(
            () ->
                companies.schedule(
                    f.company.publicId(),
                    f.contract.publicId(),
                    f.item.id(),
                    first.id(),
                    request(schedule, schedule.startAt().plusSeconds(1800)),
                    f.hr))
        .isInstanceOf(BusinessException.class);
    assertThatThrownBy(
            () ->
                companies.cancelMember(
                    f.company.publicId(), f.contract.publicId(), f.item.id(), first.id(), f.hr))
        .isInstanceOf(BusinessException.class);
    var failures =
        scheduling.schedule(
            f.company.publicId(),
            f.contract.publicId(),
            f.item.id(),
            new BatchScheduleRequest(
                List.of(
                    new ScheduleRow(second.id(), request),
                    new ScheduleRow(
                        imported.members().get(2).id(),
                        request(schedule, schedule.startAt().plusSeconds(1800))))),
            f.hr);
    assertThat(failures.get(0).ticket()).isNull();
    assertThat(failures.get(0).errorCode()).isNotBlank();
    assertThat(failures.get(1).ticket()).isNotNull();
    Long version =
        jdbc.queryForObject(
            "select package_version_id from contract_packages where id=?", Long.class, f.item.id());
    jdbc.update("update package_versions set effective_to=now() where id=?", version);
    jdbc.update(
        "insert into package_versions(package_id,version,code,name,unit_price,class,status,consultation_minutes,effective_from) select package_id,'v2',code,name,999999,class,status,30,now() from package_versions where id=?",
        version);
    var afterChange =
        companies.schedule(
            f.company.publicId(),
            f.contract.publicId(),
            f.item.id(),
            second.id(),
            request(schedule, schedule.startAt().plusSeconds(3600)),
            f.hr);
    assertThat(afterChange.price()).isEqualByComparingTo("90000");
    assertThat(
            jdbc.queryForObject(
                "select package_version_id from appointments where public_id=?",
                Long.class,
                afterChange.publicId()))
        .isEqualTo(version);
  }

  @Test
  void simultaneousCorporateBookingsForOneSlotHaveOneWinner() throws Exception {
    var f = fixture(2);
    var imported = enroll(f, List.of(employee("E1"), employee("E2")));
    var schedule = morning(f, LocalDate.now(zone()).plusDays(2), 1, 1);
    var request = request(schedule, schedule.startAt());
    var result =
        race(
            () -> bookingStatus(f, imported.members().get(0).id(), request),
            () -> bookingStatus(f, imported.members().get(1).id(), request));
    assertThat(result).containsExactlyInAnyOrder(200, 409);
  }

  @Test
  void movingCorporateAppointmentPreservesPriceAndCannotEscapeContractDates() {
    var f = fixture(1);
    var member = enroll(f, List.of(employee("MOVE"))).members().getFirst();
    var original = morning(f, LocalDate.now(zone()).plusDays(2), 12, 8);
    var booked =
        companies.schedule(
            f.company.publicId(),
            f.contract.publicId(),
            f.item.id(),
            member.id(),
            request(original, original.startAt()),
            f.hr);
    Long user = user("PATIENT");
    jdbc.update("update patients set user_id=? where public_id=?", user, member.patientPublicId());
    String path = "/api/v1/appointments/me/" + booked.publicId();
    var outside = morning(f, f.contract.endsOn().plusDays(1), 12, 8);
    var denied =
        http(
            HttpMethod.PATCH,
            path,
            token(user),
            Map.of(
                "action",
                "RESCHEDULE",
                "schedulePublicId",
                outside.publicId(),
                "startAt",
                outside.startAt()));
    assertThat(denied.getStatusCode().value()).isEqualTo(409);
    assertThat(denied.getBody().get("code")).isEqualTo("CORPORATE_DATE_OUTSIDE_CONTRACT");
    assertThat(
            jdbc.queryForObject(
                    "select start_at from appointments where public_id=?",
                    java.sql.Timestamp.class,
                    booked.publicId())
                .toInstant())
        .isEqualTo(original.startAt());
    var inside = morning(f, LocalDate.now(zone()).plusDays(46), 12, 8);
    var moved =
        http(
            HttpMethod.PATCH,
            path,
            token(user),
            Map.of(
                "action",
                "RESCHEDULE",
                "schedulePublicId",
                inside.publicId(),
                "startAt",
                inside.startAt()));
    assertThat(moved.getStatusCode().value()).isEqualTo(200);
    assertThat(
            jdbc.queryForObject(
                    "select start_at from appointments where public_id=?",
                    java.sql.Timestamp.class,
                    booked.publicId())
                .toInstant())
        .isEqualTo(inside.startAt());
    assertThat(
            jdbc.queryForObject(
                "select price_snapshot from appointments where public_id=?",
                BigDecimal.class,
                booked.publicId()))
        .isEqualByComparingTo("90000");
    assertThat(
            jdbc.queryForObject(
                "select count(*) from appointment_slots s join appointments a on a.id=s.appointment_id where a.public_id=? and s.released_at is null",
                Integer.class,
                booked.publicId()))
        .isEqualTo(3);
  }

  @Test
  void contractDateGenderAgeAndOwnershipAreEnforced() {
    var f = fixture(2);
    var member = enroll(f, List.of(employee("E1"))).members().getFirst();
    assertThatThrownBy(
            () ->
                companies.schedule(
                    f.company.publicId(),
                    f.contract.publicId(),
                    f.item.id(),
                    member.id(),
                    new ScheduleRequest(
                        UUID.randomUUID(),
                        1L,
                        1L,
                        f.contract.endsOn().plusDays(1).atStartOfDay(zone()).toInstant()),
                    f.hr))
        .isInstanceOfSatisfying(
            BusinessException.class,
            e ->
                assertThat(e.getErrorCode())
                    .isEqualTo(CompanyErrorCode.CORPORATE_DATE_OUTSIDE_CONTRACT));
    var schedule = morning(f, LocalDate.now(zone()).plusDays(2), 12, 8);
    jdbc.update(
        "update package_versions set target='FEMALE' where id=(select package_version_id from contract_packages where id=?)",
        f.item.id());
    assertThat(bookingStatus(f, member.id(), request(schedule, schedule.startAt()))).isEqualTo(409);
    jdbc.update(
        "update package_versions set target='BOTH',min_age=100 where id=(select package_version_id from contract_packages where id=?)",
        f.item.id());
    assertThat(bookingStatus(f, member.id(), request(schedule, schedule.startAt()))).isEqualTo(409);
    var other = fixture(1);
    assertThatThrownBy(
            () ->
                companies.members(
                    f.company.publicId(),
                    other.contract.publicId(),
                    other.item.id(),
                    null,
                    null,
                    null,
                    f.hr,
                    org.springframework.data.domain.PageRequest.of(0, 20)))
        .isInstanceOf(BusinessException.class);
    jdbc.update(
        "update corporate_contracts set status='CANCELLED' where public_id=?",
        f.contract.publicId());
    assertThatThrownBy(() -> enroll(f, List.of(employee("E2"))))
        .isInstanceOfSatisfying(
            BusinessException.class,
            e ->
                assertThat(e.getErrorCode())
                    .isEqualTo(CompanyErrorCode.CORPORATE_CONTRACT_INACTIVE));
  }

  @Test
  void vipSurvivesMembershipAndPersonalReturnsAfterCancellationOrExpiry() {
    var f = fixture(3);
    var rows = List.of(employee("VIP"), employee("PERSONAL"));
    var firstImport = enroll(f, rows);
    var vip =
        firstImport.members().stream()
            .filter(m -> m.employeeCode().equals("VIP"))
            .findFirst()
            .orElseThrow();
    var personal =
        firstImport.members().stream()
            .filter(m -> m.employeeCode().equals("PERSONAL"))
            .findFirst()
            .orElseThrow();
    jdbc.update("update patients set class='VIP' where public_id=?", vip.patientPublicId());
    assertThat(policy.priorityForPatient(patientId(vip.patientPublicId()))).isEqualTo(150);
    companies.cancelMember(
        f.company.publicId(), f.contract.publicId(), f.item.id(), vip.id(), f.hr);
    assertThat(patientClass(vip.patientPublicId())).isEqualTo("VIP");
    companies.cancelMember(
        f.company.publicId(), f.contract.publicId(), f.item.id(), personal.id(), f.hr);
    assertThat(patientClass(personal.patientPublicId())).isEqualTo("PERSONAL");
    enroll(f, List.of(rows.get(1)));
    jdbc.update(
        "update corporate_contracts set starts_on=current_date-10,ends_on=current_date-1 where public_id=?",
        f.contract.publicId());
    assertThat(policy.effectiveClass(patientId(personal.patientPublicId()), PatientClass.COMPANY))
        .isEqualTo(PatientClass.PERSONAL);
    policy.refreshPatientClass(patientId(personal.patientPublicId()));
    assertThat(patientClass(personal.patientPublicId())).isEqualTo("PERSONAL");
  }

  @Test
  void members_shouldSearchByNameOrCode_andFilterByWhetherTheyAreScheduled() {
    var f = fixture(5);
    var imported = enroll(f, List.of(employee("AB_1"), employee("ABX2"), employee("CD3")));
    var booked =
        imported.members().stream().filter(m -> m.employeeCode().equals("CD3")).findFirst().get();
    var schedule = morning(f, LocalDate.now(zone()).plusDays(2), 12, 8);
    var ticket =
        companies.schedule(
            f.company.publicId(),
            f.contract.publicId(),
            f.item.id(),
            booked.id(),
            request(schedule, schedule.startAt()),
            f.hr);

    assertThat(memberCodes(f, "?keyword=ab")).containsExactlyInAnyOrder("AB_1", "ABX2");
    // The underscore is a plain character, not a wildcard.
    assertThat(memberCodes(f, "?keyword=b_")).containsExactly("AB_1");
    // Names are "Employee <code>".
    assertThat(memberCodes(f, "?keyword=EMPLOYEE CD")).containsExactly("CD3");
    assertThat(memberCodes(f, "?scheduled=true")).containsExactly("CD3");
    assertThat(memberCodes(f, "?scheduled=false")).containsExactlyInAnyOrder("AB_1", "ABX2");
    assertThat(memberCodes(f, "?status=CANCELLED")).isEmpty();
    assertThat(memberCodes(f, "?size=2&sort=employeeCode")).hasSize(2);

    Map<?, ?> row = members(f, "?scheduled=true").getFirst();
    Map<?, ?> appointment = (Map<?, ?>) row.get("appointment");
    assertThat(appointment.get("code")).isEqualTo(ticket.code());
    assertThat(appointment.get("status")).isEqualTo("CONFIRMED");
    assertThat(Instant.parse((String) appointment.get("startAt"))).isEqualTo(schedule.startAt());
    assertThat(members(f, "?scheduled=false").getFirst().get("appointment")).isNull();

    // A cancelled appointment can be booked again, so it no longer counts.
    jdbc.update("update appointments set status='CANCELLED' where code=?", ticket.code());
    assertThat(memberCodes(f, "?scheduled=true")).isEmpty();
  }

  @Test
  void updateContract_shouldRefuseAStaleVersion_butStillAcceptClientsThatSendNone() {
    var f = fixture(1);
    String path =
        "/api/v1/companies/" + f.company.publicId() + "/contracts/" + f.contract.publicId();
    String token = token(f.admin.userId());
    Map<String, Object> opened = contract(path, token);
    assertThat(opened.get("version")).isNotNull();

    Map<String, Object> mine = new HashMap<>(opened);
    mine.put("note", "first");
    var saved = http(HttpMethod.PUT, path, token, mine);
    assertThat(saved.getStatusCode().value()).isEqualTo(200);
    assertThat(((Map<?, ?>) saved.getBody().get("data")).get("version"))
        .isNotEqualTo(opened.get("version"));

    Map<String, Object> stale = new HashMap<>(opened);
    stale.put("paymentTerms", "second");
    var refused = http(HttpMethod.PUT, path, token, stale);
    assertThat(refused.getStatusCode().value()).isEqualTo(409);
    assertThat(refused.getBody().get("code")).isEqualTo("CORPORATE_CONTRACT_CHANGED");
    assertThat(contract(path, token)).containsEntry("note", "first");
    assertThat(contract(path, token).get("paymentTerms")).isNull();

    stale.remove("version");
    assertThat(http(HttpMethod.PUT, path, token, stale).getStatusCode().value()).isEqualTo(200);
  }

  @SuppressWarnings("unchecked")
  private Map<String, Object> contract(String path, String token) {
    return (Map<String, Object>) http(HttpMethod.GET, path, token, null).getBody().get("data");
  }

  @SuppressWarnings("unchecked")
  private List<Map<String, Object>> members(Fixture f, String query) {
    var response =
        http(
            HttpMethod.GET,
            "/api/v1/companies/"
                + f.company.publicId()
                + "/contracts/"
                + f.contract.publicId()
                + "/packages/"
                + f.item.id()
                + "/members"
                + query,
            token(f.hr.userId()),
            null);
    assertThat(response.getStatusCode().value()).isEqualTo(200);
    return (List<Map<String, Object>>) response.getBody().get("data");
  }

  private List<Object> memberCodes(Fixture f, String query) {
    return members(f, query).stream().map(member -> member.get("employeeCode")).toList();
  }

  private Fixture fixture(int capacity) {
    var data = ScheduleTestData.create(jdbc);
    Actor admin = new Actor(user("ADMIN"), UserRole.ADMIN);
    Actor hr = new Actor(user("COMPANY"), UserRole.COMPANY);
    String suffix = UUID.randomUUID().toString();
    var company =
        companies.create(
            new CompanyRequest(
                "C-" + suffix.substring(0, 30),
                "Corp " + suffix,
                "T-" + suffix.substring(0, 20),
                "addr",
                null,
                null,
                null,
                CompanyStatus.ACTIVE),
            admin);
    companies.representative(
        company.publicId(), new RepresentativeRequest(principal(hr.userId()), true), admin);
    LocalDate today = LocalDate.now(zone());
    var contract =
        companies.createContract(
            company.publicId(),
            new ContractRequest(
                "CT-" + suffix,
                today.minusDays(1),
                today.plusDays(90),
                150,
                null,
                null,
                CorporateContractStatus.ACTIVE,
                null),
            admin);
    UUID product = UUID.randomUUID();
    Long productId =
        jdbc.queryForObject(
            "insert into medical_packages(public_id,code,name) values(?,?,?) returning id",
            Long.class,
            product,
            "P-" + suffix,
            "Package");
    jdbc.update(
        "insert into package_versions(package_id,version,code,name,unit_price,class,status,consultation_minutes,effective_from) values(?,'v1',?,'Package',120000,'STANDARD','OPENING',30,now()-interval '1 day')",
        productId,
        "P-" + suffix);
    jdbc.update(
        "insert into package_specialities(package_id,specialty_id) values(?,?)",
        productId,
        data.specialtyId());
    var item =
        companies.addPackage(
            company.publicId(),
            contract.publicId(),
            new PackageRequest(
                product, "v1", new BigDecimal("90000"), new BigDecimal("10000"), capacity),
            admin);
    return new Fixture(data, admin, hr, company, contract, item);
  }

  private record Fixture(
      ScheduleTestData data,
      Actor admin,
      Actor hr,
      CompanyResponse company,
      ContractResponse contract,
      PackageResponse item) {}

  private EmployeeRow employee(String code) {
    String identity =
        String.format(
            "%012d", Math.floorMod(UUID.randomUUID().getLeastSignificantBits(), 1000000000000L));
    return new EmployeeRow(
        code,
        new PatientCreateRequest(
            "Employee " + code,
            LocalDate.of(1990, 1, 1),
            Gender.MALE,
            "0901234567",
            null,
            "addr",
            IdentityType.CCCD,
            identity,
            "VN"));
  }

  private ImportResponse enroll(Fixture f, List<EmployeeRow> rows) {
    return companies.enroll(
        f.company.publicId(), f.contract.publicId(), f.item.id(), new ImportRequest(rows), f.hr);
  }

  private int enrollStatus(Fixture f, List<EmployeeRow> rows) {
    try {
      enroll(f, rows);
      return 200;
    } catch (BusinessException e) {
      return e.getErrorCode().status().value();
    }
  }

  private int bookingStatus(Fixture f, Long member, ScheduleRequest request) {
    try {
      companies.schedule(
          f.company.publicId(), f.contract.publicId(), f.item.id(), member, request, f.hr);
      return 200;
    } catch (BusinessException e) {
      return e.getErrorCode().status().value();
    }
  }

  private ScheduleResponse morning(Fixture f, LocalDate date, int general, int specialist) {
    Long shift = jdbc.queryForObject("select id from shifts where code='MORNING'", Long.class);
    return schedules.create(
        new SaveScheduleRequest(
            f.data.doctorId(),
            f.data.specialtyId(),
            f.data.clinicId(),
            f.data.roomId(),
            shift,
            date,
            general,
            specialist));
  }

  private ScheduleRequest request(ScheduleResponse s, Instant start) {
    return new ScheduleRequest(s.publicId(), s.clinicId(), s.doctorId(), start);
  }

  private Long user(String role) {
    return ScheduleTestData.user(jdbc, "corp_" + UUID.randomUUID(), "test-password", role);
  }

  private String principal(Long id) {
    return jdbc.queryForObject("select username from users where id=?", String.class, id);
  }

  private String token(Long user) {
    return jwt.issue(
            jdbc.queryForObject("select public_id::text from users where id=?", String.class, user))
        .accessToken();
  }

  private HttpHeaders headers(String token) {
    HttpHeaders headers = new HttpHeaders();
    if (token != null) headers.setBearerAuth(token);
    return headers;
  }

  private ResponseEntity<Map<String, Object>> http(
      HttpMethod method, String path, String token, Object body) {
    return restTemplate.exchange(
        path,
        method,
        new HttpEntity<>(body, headers(token)),
        new ParameterizedTypeReference<>() {});
  }

  private Long patientId(UUID id) {
    return jdbc.queryForObject("select id from patients where public_id=?", Long.class, id);
  }

  private String patientClass(UUID id) {
    return jdbc.queryForObject("select class from patients where public_id=?", String.class, id);
  }

  private static ZoneId zone() {
    return ZoneId.of("Asia/Ho_Chi_Minh");
  }

  private List<Integer> race(Callable<Integer> first, Callable<Integer> second) throws Exception {
    CountDownLatch start = new CountDownLatch(1);
    try (var pool = Executors.newFixedThreadPool(2)) {
      var a =
          pool.submit(
              () -> {
                start.await();
                return first.call();
              });
      var b =
          pool.submit(
              () -> {
                start.await();
                return second.call();
              });
      start.countDown();
      return List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
    }
  }
}

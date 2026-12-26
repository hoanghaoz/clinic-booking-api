package com.se100.clinic.reporting;

import static org.assertj.core.api.Assertions.*;

import com.se100.clinic.AbstractIntegrationTest;
import com.se100.clinic.ScheduleTestData;
import com.se100.clinic.auth.JwtTokenService;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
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
class ReportingIntegrationTest extends AbstractIntegrationTest {
  @Autowired JdbcTemplate jdbc;
  @Autowired JwtTokenService jwt;

  @Test
  void revenueUsesActualEventDatesVietnamBoundariesAndDoesNotMultiplySplitPayments() {
    var f = ScheduleTestData.create(jdbc);
    long schedule =
        f.schedule(
            f.doctorId(), f.roomId(), "MORNING", f.start(), f.start().plusSeconds(7200), "OPEN");
    long a = f.appointment(schedule, f.start(), 20, "COMPLETED");
    long invoice = invoice(a, "ISSUED", null);
    long cash = payment(invoice, "CASH", "SUCCEEDED", 100, "2026-12-01T17:00:00Z");
    jdbc.update(
        "insert into invoice_items(invoice_id,type,charge_key,description_snapshot,quantity,unit_price,line_total) values(?,'BASE_FEE',?,'Phí gốc',1,200,200)",
        invoice,
        UUID.randomUUID().toString());
    jdbc.update(
        "insert into invoice_items(invoice_id,type,charge_key,description_snapshot,quantity,unit_price,line_total) values(?,'ADDITIONAL',?,'Phí phát sinh',1,50,50)",
        invoice,
        UUID.randomUUID().toString());
    long card = payment(invoice, "BANK_CARD", "SUCCEEDED", 150, "2026-12-02T16:59:59Z");
    payment(invoice, "CASH", "FAILED", 900, "2026-12-02T02:00:00Z");
    payment(invoice, "CASH", "SUCCEEDED", 10, "2026-12-01T16:59:59Z");
    refund(cash, "SUCCEEDED", 20, "2026-12-02T02:00:00Z");
    long pendingPayment = payment(invoice, "CASH", "SUCCEEDED", 30, "2026-12-01T12:00:00Z");
    refund(pendingPayment, "PENDING", 30, null);
    refund(card, "SUCCEEDED", 40, "2026-12-02T17:00:00Z");
    long voided =
        invoice(
            f.appointment(schedule, f.start().plusSeconds(1800), 20, "CANCELLED"), "VOID", null);
    payment(voided, "CASH", "SUCCEEDED", 999, "2026-12-02T02:00:00Z");
    String token = token("ADMIN");
    var report =
        get(
            "/api/v1/reports/REP_06?fromDate=2026-12-02&toDate=2026-12-02&clinicId=" + f.clinicId(),
            token);
    assertThat(report.getStatusCode().value()).isEqualTo(200);
    Map<?, ?> data = (Map<?, ?>) report.getBody().get("data");
    Map<?, ?> totals = (Map<?, ?>) data.get("totals");
    assertThat(new BigDecimal(totals.get("collected").toString())).isEqualByComparingTo("250");
    assertThat(new BigDecimal(totals.get("refunded").toString())).isEqualByComparingTo("20");
    assertThat(new BigDecimal(totals.get("netRevenue").toString())).isEqualByComparingTo("230");
    assertThat((List<?>) data.get("rows")).hasSize(2);
    var next =
        get(
            "/api/v1/reports/REP_06?fromDate=2026-12-03&toDate=2026-12-03&clinicId=" + f.clinicId(),
            token);
    Map<?, ?> nextTotals = (Map<?, ?>) ((Map<?, ?>) next.getBody().get("data")).get("totals");
    assertThat(new BigDecimal(nextTotals.get("netRevenue").toString())).isEqualByComparingTo("-40");
    var mix =
        get(
            "/api/v1/reports/REP_02?fromDate=2026-12-02&toDate=2026-12-02&clinicId=" + f.clinicId(),
            token);
    assertThat(mix.getStatusCode().value()).isEqualTo(200);
    Map<?, ?> mixTotals = (Map<?, ?>) ((Map<?, ?>) mix.getBody().get("data")).get("totals");
    assertThat(new BigDecimal(mixTotals.get("additionalRevenue").toString()))
        .isEqualByComparingTo("46");
    assertThat(new BigDecimal(mixTotals.get("baseRevenue").toString())).isEqualByComparingTo("184");
  }

  @Test
  void occupancyWeightsTwentyAndThirtyMinuteAppointmentsAndHandlesZeroCapacity() {
    var f = ScheduleTestData.create(jdbc);
    long schedule =
        f.schedule(
            f.doctorId(), f.roomId(), "MORNING", f.start(), f.start().plusSeconds(6000), "OPEN");
    f.schedule(
        f.secondDoctorId(),
        f.secondRoomId(),
        "MORNING",
        f.start(),
        f.start().plusSeconds(6000),
        "OPEN");
    for (int i = 0; i < 10; i++)
      jdbc.update(
          "insert into doctor_schedule_slots(schedule_id,start_at,end_at,status) values(?,?,?,'AVAILABLE')",
          schedule,
          Timestamp.from(f.start().plusSeconds(i * 600L)),
          Timestamp.from(f.start().plusSeconds((i + 1) * 600L)));
    f.appointment(schedule, f.start(), 20, "CONFIRMED");
    f.appointment(schedule, f.start().plusSeconds(1200), 30, "COMPLETED");
    f.appointment(schedule, f.start().plusSeconds(3000), 20, "CANCELLED");
    var response =
        get(
            "/api/v1/reports/REP_01?fromDate="
                + f.workDate()
                + "&toDate="
                + f.workDate()
                + "&groupBy=WEEK&clinicId="
                + f.clinicId(),
            token("ADMIN"));
    assertThat(response.getStatusCode().value()).isEqualTo(200);
    Map<?, ?> totals = (Map<?, ?>) ((Map<?, ?>) response.getBody().get("data")).get("totals");
    assertThat(new BigDecimal(totals.get("bookedMinutes").toString())).isEqualByComparingTo("50");
    assertThat(new BigDecimal(totals.get("capacityMinutes").toString()))
        .isEqualByComparingTo("100");
    assertThat(new BigDecimal(totals.get("occupancyPercent").toString()))
        .isEqualByComparingTo("50");
    assertThat(new BigDecimal(totals.get("visits").toString())).isEqualByComparingTo("2");
  }

  @Test
  void cardReportUsesTheSameExpiryAndRevocationRulesAsPatientFlow() {
    var expired = ScheduleTestData.create(jdbc);
    var soon = ScheduleTestData.create(jdbc);
    var active = ScheduleTestData.create(jdbc);
    var revoked = ScheduleTestData.create(jdbc);
    jdbc.update(
        "update patients set card_number=?,card_expires_at=now() where id=?",
        "EXP" + UUID.randomUUID(),
        expired.patientId());
    jdbc.update(
        "update patients set card_number=?,card_expires_at=now()+interval '30 days'-interval '1 minute' where id=?",
        "SOON" + UUID.randomUUID(),
        soon.patientId());
    jdbc.update(
        "update patients set card_number=?,card_expires_at=now()+interval '31 days' where id=?",
        "ACT" + UUID.randomUUID(),
        active.patientId());
    jdbc.update(
        "update patients set card_number=?,card_expires_at=now()-interval '1 day',card_revoked_at=now() where id=?",
        "REV" + UUID.randomUUID(),
        revoked.patientId());
    var response = get("/api/v1/reports/REP_04", token("ADMIN"));
    assertThat(response.getStatusCode().value()).isEqualTo(200);
    List<?> rows = (List<?>) ((Map<?, ?>) response.getBody().get("data")).get("rows");
    List<String> statuses =
        rows.stream().map(row -> String.valueOf(((Map<?, ?>) row).get("status"))).toList();
    assertThat(statuses).contains("EXPIRED", "EXPIRING_SOON");
    String activeCode =
        jdbc.queryForObject(
            "select card_number from patients where id=?", String.class, active.patientId());
    String revokedCode =
        jdbc.queryForObject(
            "select card_number from patients where id=?", String.class, revoked.patientId());
    assertThat(
            rows.stream().map(row -> String.valueOf(((Map<?, ?>) row).get("cardNumber"))).toList())
        .doesNotContain(activeCode, revokedCode);
  }

  @Test
  void reportsAndDownloadsHaveIdenticalAuthorizationAndInvalidRangesAreRejected() {
    for (String role : List.of("PATIENT", "DOCTOR", "MEDICAL_STAFF", "COMPANY")) {
      String token = token(role);
      assertThat(get("/api/v1/reports/REP_06", token).getStatusCode().value()).isEqualTo(403);
      assertThat(
              download("/api/v1/reports/REP_06/export?format=XLSX", token).getStatusCode().value())
          .isEqualTo(403);
      assertThat(
              download("/api/v1/reports/REP_06/export?format=PDF", token).getStatusCode().value())
          .isEqualTo(403);
    }
    assertThat(get("/api/v1/reports/REP_06", null).getStatusCode().value()).isEqualTo(401);
    String admin = token("ADMIN");
    for (String params :
        List.of(
            "fromDate=2026-12-16&toDate=2026-12-01",
            "fromDate=2025-01-01&toDate=2026-12-01",
            "specialtyId=1",
            "clinicId=-1"))
      assertThat(get("/api/v1/reports/REP_06?" + params, admin).getStatusCode().value())
          .isEqualTo(400);
    for (String format : List.of("XLSX", "PDF")) {
      var response =
          download(
              "/api/v1/reports/REP_06/export?format=" + format + "&clinicId=9223372036854775806",
              admin);
      assertThat(response.getStatusCode().value()).isEqualTo(200);
      assertThat(response.getHeaders().getCacheControl()).contains("no-store");
      assertThat(response.getHeaders().getFirst("Content-Disposition")).contains("attachment");
      assertThat(response.getBody()).isNotEmpty();
    }
    // Execute all provider SQL against migrated PostgreSQL, including zero-capacity schedules.
    for (ReportCode code : ReportCode.values())
      assertThat(get("/api/v1/reports/" + code, admin).getStatusCode().value())
          .as(code.name())
          .isEqualTo(200);
  }

  @Test
  void corporateProgressIsDistinctCompletionBasedHistoricalAndScopedToHr() {
    var f = ScheduleTestData.create(jdbc);
    var second = ScheduleTestData.create(jdbc);
    var third = ScheduleTestData.create(jdbc);
    UUID company = UUID.randomUUID(), contract = UUID.randomUUID();
    long adminId = user("ADMIN"), hr = user("COMPANY");
    long companyId =
        jdbc.queryForObject(
            "insert into companies(public_id,code,name,tax_code,address) values(?,?,'Công ty mẫu',?,'HCM') returning id",
            Long.class,
            company,
            "C" + company.toString().substring(0, 20),
            company.toString().substring(0, 25));
    long contractId =
        jdbc.queryForObject(
            "insert into corporate_contracts(public_id,company_id,code,starts_on,ends_on,status,created_by_user_id) values(?,?,?,'2026-01-01','2026-11-30','COMPLETED',?) returning id",
            Long.class,
            contract,
            companyId,
            "HD" + contract,
            adminId);
    jdbc.update(
        "insert into company_users(company_id,user_id,is_active) values(?,?,true)", companyId, hr);
    long product =
        jdbc.queryForObject(
            "insert into medical_packages(public_id,code,name) values(?,?,'Gói mẫu') returning id",
            Long.class,
            UUID.randomUUID(),
            "P" + contract);
    long version =
        jdbc.queryForObject(
            "insert into package_versions(package_id,version,code,name,unit_price,class,status,consultation_minutes,effective_from) values(?,'v1',?,'Gói mẫu',100,'STANDARD','OPENING',20,now()) returning id",
            Long.class,
            product,
            "P" + contract);
    long item =
        jdbc.queryForObject(
            "insert into contract_packages(contract_id,package_version_id,agreed_price) values(?,?,100) returning id",
            Long.class,
            contractId,
            version);
    long firstMember = member(item, f.patientId(), "NV1", hr),
        secondMember = member(item, second.patientId(), "NV2", hr),
        thirdMember = member(item, third.patientId(), "NV3", hr);
    long anotherVersion =
        jdbc.queryForObject(
            "insert into package_versions(package_id,version,code,name,unit_price,class,status,consultation_minutes,effective_from) values(?,'v2',?,'Gói mẫu 2',100,'STANDARD','OPENING',20,now()) returning id",
            Long.class,
            product,
            "P2" + contract);
    long anotherItem =
        jdbc.queryForObject(
            "insert into contract_packages(contract_id,package_version_id,agreed_price) values(?,?,100) returning id",
            Long.class,
            contractId,
            anotherVersion);
    long anotherMember = member(anotherItem, f.patientId(), "NV1", hr);
    long schedule =
        f.schedule(
            f.doctorId(), f.roomId(), "MORNING", f.start(), f.start().plusSeconds(7200), "OPEN");
    long staffUser = user("MEDICAL_STAFF");
    long staff =
        jdbc.queryForObject(
            "insert into staffs(public_id,user_id,name,status) values(?,?,'Nhân viên mẫu','WORKING') returning id",
            Long.class,
            UUID.randomUUID(),
            staffUser);
    for (int i = 0; i < 2; i++) {
      long a =
          appointment(
              f, schedule, i == 0 ? firstMember : anotherMember, f.patientId(), i, "COMPLETED");
      jdbc.update(
          "insert into medical_visits(public_id,code,patient_id,appointment_id,received_by_staff_id,received_at,status,completed_at) values(?,?,?,?,?,now(),'COMPLETED','2026-12-14T04:00:00Z')",
          UUID.randomUUID(),
          "MV" + UUID.randomUUID(),
          f.patientId(),
          a,
          staff);
    }
    appointment(f, schedule, secondMember, second.patientId(), 3, "CANCELLED");
    appointment(f, schedule, secondMember, second.patientId(), 4, "NO_SHOW");
    long last = appointment(f, schedule, thirdMember, third.patientId(), 5, "CONFIRMED");
    invoice(last, "ISSUED", contractId);
    String path = "/api/v1/companies/" + company + "/contracts/" + contract + "/progress";
    var response = get(path, tokenFor(hr));
    assertThat(response.getStatusCode().value()).isEqualTo(200);
    Map<?, ?> p = (Map<?, ?>) response.getBody().get("data");
    assertThat(p.get("registered")).isEqualTo(3);
    assertThat(p.get("scheduled")).isEqualTo(2);
    assertThat(p.get("completed")).isEqualTo(1);
    assertThat(p.get("notExamined")).isEqualTo(2);
    assertThat(new BigDecimal(p.get("contractValue").toString())).isEqualByComparingTo("400");
    assertThat(new BigDecimal(p.get("invoicedAmount").toString())).isEqualByComparingTo("1000");
    assertThat(get(path, token("COMPANY")).getStatusCode().value()).isEqualTo(403);
    assertThat(get(path + "/members", tokenFor(hr)).getStatusCode().value()).isEqualTo(200);
    var report =
        get(
            "/api/v1/reports/REP_05?contractId="
                + contract
                + "&fromDate=2026-12-01&toDate=2026-12-16",
            tokenFor(adminId));
    assertThat(report.getStatusCode().value()).isEqualTo(200);
    List<?> rows = (List<?>) ((Map<?, ?>) report.getBody().get("data")).get("rows");
    assertThat(((Map<?, ?>) rows.getFirst()).get("completed")).isEqualTo(1);
    jdbc.update(
        "update company_users set is_active=false where company_id=? and user_id=?", companyId, hr);
    assertThat(get(path, tokenFor(hr)).getStatusCode().value()).isEqualTo(403);
  }

  @Test
  void productMixShowsSharesOfPackagesStandaloneServicesAndAdditionalCharges() {
    var f = ScheduleTestData.create(jdbc);
    long schedule =
        f.schedule(
            f.doctorId(), f.roomId(), "MORNING", f.start(), f.start().plusSeconds(7200), "OPEN");
    var member = f.corporateMember("100");
    long packaged = f.appointment(schedule, f.start(), 20, "COMPLETED");
    jdbc.update(
        "update appointments set package_version_id = (select cp.package_version_id"
            + " from contract_members m join contract_packages cp on cp.id = m.contract_package_id"
            + " where m.id = ?) where id = ?",
        member.id(),
        packaged);
    long single = f.appointment(schedule, f.start().plusSeconds(1200), 20, "COMPLETED");
    jdbc.update(
        "update appointments set service_id = (select id from medical_services where public_id = ?)"
            + " where id = ?",
        service(),
        single);
    long packagedInvoice = invoice(packaged, "ISSUED", null);
    item(packagedInvoice, "BASE_FEE", 300);
    item(packagedInvoice, "ADDITIONAL", 100);
    payment(packagedInvoice, "BANK_CARD", "SUCCEEDED", 400, "2026-12-02T02:00:00Z");
    long singleInvoice = invoice(single, "ISSUED", null);
    item(singleInvoice, "BASE_FEE", 100);
    payment(singleInvoice, "CASH", "SUCCEEDED", 100, "2026-12-02T02:00:00Z");
    String admin = token("ADMIN");
    String path = "/api/v1/reports/REP_02?fromDate=2026-12-02&toDate=2026-12-02&clinicId=";

    Map<?, ?> totals = totals(get(path + f.clinicId(), admin));
    assertThat(new BigDecimal(totals.get("packagePercent").toString())).isEqualByComparingTo("60");
    assertThat(new BigDecimal(totals.get("servicePercent").toString())).isEqualByComparingTo("20");
    assertThat(new BigDecimal(totals.get("additionalPercent").toString()))
        .isEqualByComparingTo("20");

    Map<?, ?> empty = totals(get(path + "9223372036854775806", admin));
    for (String key : List.of("packagePercent", "servicePercent", "additionalPercent"))
      assertThat(new BigDecimal(empty.get(key).toString())).as(key).isEqualByComparingTo("0");
  }

  private static Map<?, ?> totals(ResponseEntity<Map> response) {
    assertThat(response.getStatusCode().value()).isEqualTo(200);
    return (Map<?, ?>) ((Map<?, ?>) response.getBody().get("data")).get("totals");
  }

  private UUID service() {
    UUID id = UUID.randomUUID();
    jdbc.update(
        "insert into medical_services(public_id,name,price,duration_minutes) values(?,'Khám lẻ',100,20)",
        id);
    return id;
  }

  private void item(long invoice, String type, int amount) {
    jdbc.update(
        "insert into invoice_items(invoice_id,type,charge_key,description_snapshot,quantity,unit_price,line_total) values(?,?,?,'Phí',1,?,?)",
        invoice,
        type,
        UUID.randomUUID().toString(),
        amount,
        amount);
  }

  private long member(long item, long patient, String code, long user) {
    return jdbc.queryForObject(
        "insert into contract_members(contract_package_id,patient_id,employee_code,uploaded_by_user_id) values(?,?,?,?) returning id",
        Long.class,
        item,
        patient,
        code,
        user);
  }

  private long appointment(
      ScheduleTestData f, long schedule, long member, long patient, int offset, String status) {
    long id = f.appointment(schedule, f.start().plusSeconds(offset * 1200L), 20, status);
    jdbc.update(
        "update appointments set contract_member_id=?,patient_id=? where id=?",
        member,
        patient,
        id);
    return id;
  }

  private long invoice(long appointment, String status, Long contractId) {
    return jdbc.queryForObject(
        "insert into invoices(public_id,code,appointment_id,buyer_name_snapshot,subtotal,total_amount,status,payer,contract_id,issued_at) values(?,?,?,'Mẫu',1000,1000,?,?,?,now()) returning id",
        Long.class,
        UUID.randomUUID(),
        "I" + UUID.randomUUID(),
        appointment,
        status,
        contractId == null ? "PATIENT" : "COMPANY",
        contractId);
  }

  private long payment(long invoice, String method, String status, int amount, String at) {
    String unique = UUID.randomUUID().toString();
    return jdbc.queryForObject(
        "insert into payments(public_id,receipt_code,invoice_id,kind,method,amount,status,idempotency_key,paid_at) values(?,?,?,'SETTLEMENT',?,?,?,?,?) returning id",
        Long.class,
        UUID.randomUUID(),
        "P" + unique,
        invoice,
        method,
        amount,
        status,
        unique,
        Timestamp.from(Instant.parse(at)));
  }

  private void refund(long payment, String status, int amount, String at) {
    String unique = UUID.randomUUID().toString();
    jdbc.update(
        "insert into refunds(public_id,code,payment_id,reason,amount,status,idempotency_key,refunded_at) values(?,?,?,'OVERPAYMENT',?,?,?,?)",
        UUID.randomUUID(),
        "R" + unique,
        payment,
        amount,
        status,
        unique,
        at == null ? null : Timestamp.from(Instant.parse(at)));
  }

  private long user(String role) {
    return ScheduleTestData.user(jdbc, "report_" + UUID.randomUUID(), "test-password", role);
  }

  private String token(String role) {
    return tokenFor(user(role));
  }

  private String tokenFor(long id) {
    return jwt.issue(
            jdbc.queryForObject("select public_id::text from users where id=?", String.class, id))
        .accessToken();
  }

  private HttpHeaders headers(String token) {
    var h = new HttpHeaders();
    if (token != null) h.setBearerAuth(token);
    return h;
  }

  @SuppressWarnings("unchecked")
  private ResponseEntity<Map> get(String path, String token) {
    return restTemplate.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(token)), Map.class);
  }

  private ResponseEntity<byte[]> download(String path, String token) {
    return restTemplate.exchange(
        path, HttpMethod.GET, new HttpEntity<>(headers(token)), byte[].class);
  }
}

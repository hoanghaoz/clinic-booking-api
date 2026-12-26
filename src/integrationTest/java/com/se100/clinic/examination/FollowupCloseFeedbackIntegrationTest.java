package com.se100.clinic.examination;

import static org.assertj.core.api.Assertions.assertThat;

import com.se100.clinic.AbstractIntegrationTest;
import com.se100.clinic.ScheduleTestData;
import com.se100.clinic.schedule.ScheduleDtos.SaveScheduleRequest;
import com.se100.clinic.schedule.ScheduleService;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.openpdf.text.pdf.PdfReader;
import org.openpdf.text.pdf.parser.PdfTextExtractor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/**
 * EXAM-08..10 and EXT-13: the follow-up appointment, closing the record, the patient's view and
 * report, and the patient's feedback.
 */
@TestPropertySource(
    properties = {
      "app.security.jwt.enabled=true",
      "app.security.jwt.secret=test-only-random-key-0123456789-abcdef"
    })
@Import(FollowupCloseFeedbackIntegrationTest.Events.class)
class FollowupCloseFeedbackIntegrationTest extends AbstractIntegrationTest {

  private static final String VISITS = "/api/v1/medical-visits";
  private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

  /** Records every published VisitCompleted, to prove a close publishes exactly one. */
  static class EventLog {
    final List<VisitCompleted> completed = new CopyOnWriteArrayList<>();

    @EventListener
    void on(VisitCompleted event) {
      completed.add(event);
    }
  }

  @TestConfiguration
  static class Events {
    @Bean
    EventLog eventLog() {
      return new EventLog();
    }
  }

  @Autowired private JdbcTemplate jdbc;
  @Autowired private ScheduleService schedules;
  @Autowired private EventLog events;

  // ---- EXAM-08 -------------------------------------------------------------------------------

  @Test
  void followup_shouldBookThroughTheNormalPath_andNotifyThePatient() {
    var f = new Fixture();
    String visit = f.openVisit(f.data.patientId());
    LocalDate day = f.followupDay(14, 12);
    Instant start = f.firstWindow(visit, day);

    var created =
        post(
            visit + "/followup",
            f.doctorToken,
            Map.of("startAt", start.toString(), "note", "Mang theo kết quả"));

    assertThat(status(created)).isEqualTo(201);
    var followup = data(created);
    assertThat(followup)
        .containsEntry("note", "Mang theo kết quả")
        .containsEntry("doctorName", "Test doctor")
        .containsEntry("clinicName", "Test clinic");
    assertThat(Instant.parse((String) followup.get("startAt"))).isEqualTo(start);
    assertThat(((String) followup.get("code"))).startsWith("AP-");
    assertThat(
            jdbc.queryForMap(
                """
                select a.status, a.deposit_required, a.service_id is not null as has_service,
                       a.followup_visit_id = mv.id as linked
                from appointments a join medical_visits mv on mv.public_id = ?::uuid
                where a.public_id = ?::uuid
                """,
                visit,
                followup.get("appointmentPublicId")))
        .containsEntry("status", "CONFIRMED")
        .containsEntry("has_service", true)
        .containsEntry("linked", true);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from outbox_messages where payload::text like ?",
                Integer.class,
                "%" + followup.get("code") + "%"))
        .isEqualTo(1);

    var patient = get(VISITS + "/me/" + visit, f.patientToken);
    assertThat(map(data(patient).get("followup"))).containsEntry("code", followup.get("code"));
    assertThat(data(get(VISITS + "/" + visit + "/followup", f.doctorToken)))
        .containsEntry("code", followup.get("code"));
  }

  @Test
  void followup_shouldCreateOneAppointment_whenAskedTwice() {
    var f = new Fixture();
    String visit = f.openVisit(f.data.patientId());
    LocalDate day = f.followupDay(15, 12);
    List<Instant> windows = f.windows(visit, day);
    var first =
        post(visit + "/followup", f.doctorToken, Map.of("startAt", windows.get(0).toString()));
    var second =
        post(visit + "/followup", f.doctorToken, Map.of("startAt", windows.get(1).toString()));

    assertThat(status(first)).isEqualTo(201);
    assertThat(status(second)).isEqualTo(200);
    assertThat(data(second))
        .containsEntry("appointmentPublicId", data(first).get("appointmentPublicId"));
    assertThat(
            jdbc.queryForObject(
                """
                select count(*) from appointments a join medical_visits mv on mv.id = a.followup_visit_id
                where mv.public_id = ?::uuid
                """,
                Integer.class,
                visit))
        .isEqualTo(1);
  }

  @Test
  void followup_shouldBeRejected_inThePastTooFarOrWithoutASchedule() {
    var f = new Fixture();
    String visit = f.openVisit(f.data.patientId());
    f.followupDay(16, 12);

    var past =
        post(
            visit + "/followup",
            f.doctorToken,
            Map.of("startAt", Instant.now().minus(1, ChronoUnit.HOURS).toString()));
    assertThat(status(past)).isEqualTo(400);
    assertThat(code(past)).isEqualTo("BOOKING_START_IN_PAST");

    var far =
        post(
            visit + "/followup",
            f.doctorToken,
            Map.of("startAt", Instant.now().plus(100, ChronoUnit.DAYS).toString()));
    assertThat(status(far)).isEqualTo(400);
    assertThat(code(far)).isEqualTo("FOLLOWUP_TOO_FAR");

    LocalDate noSchedule = LocalDate.now(ZONE).plusDays(40);
    assertThat(
            maps(
                get(
                        VISITS + "/" + visit + "/followup/availability?date=" + noSchedule,
                        f.doctorToken)
                    .getBody()
                    .get("data")))
        .isEmpty();
    var none =
        post(
            visit + "/followup",
            f.doctorToken,
            Map.of("startAt", noSchedule.atTime(8, 0).atZone(ZONE).toInstant().toString()));
    assertThat(status(none)).isEqualTo(409);
    assertThat(code(none)).isEqualTo("FOLLOWUP_SLOT_UNAVAILABLE");
    assertThat(
            jdbc.queryForObject(
                "select count(*) from appointments where followup_visit_id is not null and patient_id = ?",
                Integer.class,
                f.data.patientId()))
        .isZero();
  }

  @Test
  void followup_shouldBeRejected_whenTheSlotIsFull() {
    var f = new Fixture();
    String visit = f.openVisit(f.data.patientId());
    String otherVisit = f.openVisit(f.secondPatient());
    LocalDate day = f.followupDay(17, 1);
    Instant start = f.firstWindow(visit, day);

    assertThat(
            status(post(visit + "/followup", f.doctorToken, Map.of("startAt", start.toString()))))
        .isEqualTo(201);
    var full = post(otherVisit + "/followup", f.doctorToken, Map.of("startAt", start.toString()));

    assertThat(status(full)).isEqualTo(409);
    assertThat(code(full)).isEqualTo("FOLLOWUP_SLOT_UNAVAILABLE");
    assertThat(
            maps(
                get(VISITS + "/" + otherVisit + "/followup/availability?date=" + day, f.doctorToken)
                    .getBody()
                    .get("data")))
        .isEmpty();
  }

  @Test
  void followup_shouldBeForbidden_toAnotherDoctorAndToAPatient() {
    var f = new Fixture();
    String visit = f.openVisit(f.data.patientId());
    LocalDate day = f.followupDay(18, 12);
    Instant start = f.firstWindow(visit, day);
    var body = Map.of("startAt", start.toString());

    var other = post(visit + "/followup", f.otherDoctorToken, body);
    assertThat(status(other)).isEqualTo(403);
    assertThat(code(other)).isEqualTo("VISIT_NOT_ASSIGNED");
    assertThat(
            status(
                get(
                    VISITS + "/" + visit + "/followup/availability?date=" + day,
                    f.otherDoctorToken)))
        .isEqualTo(403);
    assertThat(status(post(visit + "/followup", f.patientToken, body))).isEqualTo(403);
    assertThat(status(post(visit + "/followup", null, body))).isEqualTo(401);
    assertThat(status(post(visit + "/followup", f.doctorToken, Map.of("note", "x"))))
        .isEqualTo(400);
  }

  // ---- EXAM-09 -------------------------------------------------------------------------------

  @Test
  void close_shouldListEverythingThatIsMissing() {
    var f = new Fixture();
    String visit = f.openVisit(f.data.patientId());
    f.addOrder(visit, "Công thức máu");

    var check = get(VISITS + "/" + visit + "/close-check", f.doctorToken);
    assertThat(status(check)).isEqualTo(200);
    assertThat(data(check)).containsEntry("ready", false);
    var missing = maps(data(check).get("missing"));
    assertThat(missing)
        .extracting(item -> item.get("code"))
        .containsExactly("ORDERS_PENDING", "SUMMARY_NOT_ISSUED", "UNSETTLED");
    assertThat(maps(List.of(missing.get(0))).getFirst().get("items"))
        .isEqualTo(List.of("Công thức máu"));

    var refused = post(visit + "/close", f.doctorToken, null);
    assertThat(status(refused)).isEqualTo(409);
    assertThat(code(refused)).isEqualTo("VISIT_NOT_READY");
    assertThat(maps(refused.getBody().get("missing"))).hasSize(3);
    assertThat(visitStatus(visit)).isEqualTo("IN_PROGRESS");
    assertThat(eventsOf(visit)).isZero();
    assertThat(status(get(VISITS + "/" + visit + "/close-check", f.otherDoctorToken)))
        .isEqualTo(403);
  }

  @Test
  void close_shouldPublishOneEvent_whenClosedTwiceAtTheSameTime() throws Exception {
    var f = new Fixture();
    String visit = f.openVisit(f.data.patientId());
    f.makeReady(visit);
    assertThat(data(get(VISITS + "/" + visit + "/close-check", f.doctorToken)))
        .containsEntry("ready", true);

    var pool = Executors.newFixedThreadPool(2);
    var start = new CountDownLatch(1);
    List<Future<Integer>> calls = new ArrayList<>();
    for (int i = 0; i < 2; i++) {
      calls.add(
          pool.submit(
              () -> {
                start.await();
                return status(post(visit + "/close", f.doctorToken, null));
              }));
    }
    start.countDown();
    List<Integer> statuses = new ArrayList<>();
    for (var call : calls) {
      statuses.add(call.get());
    }
    pool.shutdown();

    assertThat(statuses).containsExactlyInAnyOrder(200, 409);
    assertThat(visitStatus(visit)).isEqualTo("COMPLETED");
    assertThat(eventsOf(visit)).isEqualTo(1);
    var again = post(visit + "/close", f.doctorToken, null);
    assertThat(code(again)).isEqualTo("VISIT_CLOSED");
    assertThat(eventsOf(visit)).isEqualTo(1);
  }

  // ---- CORP-04 -------------------------------------------------------------------------------

  @Test
  void close_shouldBillTheCompany_andReturnTheDepositOfAContractVisit() {
    var f = new Fixture();
    String visit = f.openVisit(f.data.patientId());
    var member = f.putUnderContract(visit, "90000");
    f.issueSummary(visit);
    f.collect(visit, "10000");

    var closed = post(visit + "/close", f.doctorToken, null);

    assertThat(status(closed)).isEqualTo(200);
    var settlement = map(data(closed).get("settlement"));
    assertThat(money(settlement.get("totalFee"))).isEqualByComparingTo("0");
    assertThat(money(settlement.get("amountToReturn"))).isEqualByComparingTo("10000");
    assertThat(invoices(visit))
        .extracting(
            i -> i.get("payer") + " " + i.get("status") + " " + money(i.get("total_amount")))
        .containsExactly("PATIENT ISSUED 0.00", "COMPANY ISSUED 90000.00");
    var company = invoices(visit).get(1);
    assertThat(company)
        .containsEntry("company_id", member.companyId())
        .containsEntry("contract_id", member.contractId())
        .containsEntry("buyer_name_snapshot", "Công ty mẫu")
        .containsEntry("buyer_address_snapshot", "1 Xa lộ Hà Nội");
    assertThat((String) company.get("buyer_tax_code_snapshot")).startsWith("TAX");

    var progress =
        get(
            "/api/v1/companies/"
                + member.companyPublicId()
                + "/contracts/"
                + member.contractPublicId()
                + "/progress",
            f.adminToken);
    assertThat(money(data(progress).get("invoicedAmount"))).isEqualByComparingTo("90000");
    assertThat(data(progress)).containsEntry("completed", 1);
  }

  @Test
  void close_shouldAskThePatientOnlyForExtras_underAContract() {
    var f = new Fixture();
    String visit = f.openVisit(f.data.patientId());
    f.putUnderContract(visit, "90000");
    f.verifiedOrder(visit, 50000);
    f.issueSummary(visit);

    var check = get(VISITS + "/" + visit + "/close-check", f.doctorToken);
    assertThat(maps(data(check).get("missing")))
        .extracting(item -> item.get("message"))
        .containsExactly("Còn phải thu 50.000 đ");
    f.collect(visit, "50000");
    assertThat(status(post(visit + "/close", f.doctorToken, null))).isEqualTo(200);

    assertThat(invoices(visit))
        .extracting(i -> i.get("payer") + " " + money(i.get("total_amount")))
        .containsExactly("PATIENT 50000.00", "COMPANY 90000.00");
  }

  @Test
  void close_shouldLeaveOnlyTheCompanyInvoice_whenTheContractCoversEverything() {
    var f = new Fixture();
    String visit = f.openVisit(f.data.patientId());
    f.putUnderContract(visit, "90000");
    f.issueSummary(visit);

    assertThat(status(post(visit + "/close", f.doctorToken, null))).isEqualTo(200);

    assertThat(invoices(visit))
        .extracting(i -> i.get("payer") + " " + money(i.get("total_amount")))
        .containsExactly("COMPANY 90000.00");
    // The counter looks codes up in upper case, which is how booking writes them.
    String code =
        jdbc.queryForObject(
            "update appointments set code = upper(code) where id = (select appointment_id from"
                + " medical_visits where public_id = ?::uuid) returning code",
            String.class,
            visit);
    var ledger = get("/api/v1/payments/appointments/" + code + "/ledger", f.staffToken);
    assertThat(status(ledger)).isEqualTo(200);
    assertThat(maps(data(ledger).get("invoices")))
        .extracting(i -> i.get("payer"))
        .containsExactly("COMPANY");
  }

  private List<Map<String, Object>> invoices(String visit) {
    return jdbc.queryForList(
        "select i.* from invoices i join medical_visits v on v.appointment_id = i.appointment_id"
            + " where v.public_id = ?::uuid order by i.id",
        visit);
  }

  private static BigDecimal money(Object value) {
    return new BigDecimal(value.toString());
  }

  // ---- EXAM-10 -------------------------------------------------------------------------------

  @Test
  void patient_shouldNotSeeUnreleasedResults_norAnotherPatientsVisit() {
    var f = new Fixture();
    String visit = f.openVisit(f.data.patientId());
    String other = f.openVisit(f.secondPatient());
    String order = f.addOrder(visit, "Siêu âm");
    assertThat(
            status(
                call(
                    HttpMethod.PUT,
                    "/api/v1/medical-orders/" + order + "/result",
                    f.doctorToken,
                    Map.of("resultText", "Bản nháp"))))
        .isEqualTo(200);

    var detail = get(VISITS + "/me/" + visit, f.patientToken);

    assertThat(status(detail)).isEqualTo(200);
    assertThat(maps(data(detail).get("orders")))
        .singleElement()
        .satisfies(o -> assertThat(o.get("result")).isNull());
    assertThat(data(detail).get("followup")).isNull();
    assertThat(data(detail).get("feedback")).isNull();
    var foreign = get(VISITS + "/me/" + other, f.patientToken);
    assertThat(status(foreign)).isEqualTo(404);
  }

  @Test
  void report_shouldBeADraftUntilClosed_andOnlyForTheDoctorOrClinicStaff() throws Exception {
    var f = new Fixture();
    String visit = f.openVisit(f.data.patientId());
    f.makeReady(visit);

    var draft =
        restTemplate.exchange(
            VISITS + "/" + visit + "/report.pdf",
            HttpMethod.GET,
            new HttpEntity<>(auth(f.doctorToken)),
            byte[].class);
    assertThat(status(draft)).isEqualTo(200);
    assertThat(draft.getHeaders().getContentType().toString()).isEqualTo("application/pdf");
    assertThat(draft.getHeaders().getContentDisposition().getFilename())
        .startsWith("phieu-ket-qua-")
        .endsWith(".pdf");
    assertThat(text(draft.getBody()))
        .contains("BẢN TẠM - CHƯA HOÀN TẤT")
        .contains("Viêm họng")
        .contains("Nguyễn Văn Đạt");

    assertThat(status(post(visit + "/close", f.doctorToken, null))).isEqualTo(200);
    var closed =
        restTemplate.exchange(
            VISITS + "/" + visit + "/report.pdf",
            HttpMethod.GET,
            new HttpEntity<>(auth(f.staffToken)),
            byte[].class);
    assertThat(status(closed)).isEqualTo(200);
    assertThat(text(closed.getBody()))
        .doesNotContain("CHƯA HOÀN TẤT")
        .contains("PHIẾU KẾT QUẢ KHÁM BỆNH");

    assertThat(status(get(VISITS + "/" + visit + "/report.pdf", f.otherDoctorToken)))
        .isEqualTo(403);
    assertThat(status(get(VISITS + "/" + visit + "/report.pdf", f.outsiderToken))).isEqualTo(403);
    assertThat(status(get(VISITS + "/" + visit + "/report.pdf", f.patientToken))).isEqualTo(403);
  }

  // ---- EXT-13 --------------------------------------------------------------------------------

  @Test
  void feedback_shouldBeAcceptedOnceAfterCompletion() {
    var f = new Fixture();
    String visit = f.openVisit(f.data.patientId());
    String other = f.openVisit(f.secondPatient());
    var body = Map.of("doctorRating", 5, "serviceRating", 4, "comment", "Bác sĩ tận tâm");
    String path = VISITS + "/me/" + visit + "/feedback";

    var early = call(HttpMethod.POST, path, f.patientToken, body);
    assertThat(status(early)).isEqualTo(409);
    assertThat(code(early)).isEqualTo("VISIT_NOT_COMPLETED");

    f.makeReady(visit);
    assertThat(status(post(visit + "/close", f.doctorToken, null))).isEqualTo(200);

    assertThat(
            status(
                call(HttpMethod.POST, VISITS + "/me/" + other + "/feedback", f.patientToken, body)))
        .isEqualTo(404);
    var created = call(HttpMethod.POST, path, f.patientToken, body);
    assertThat(status(created)).isEqualTo(201);
    assertThat(data(created))
        .containsEntry("doctorRating", 5)
        .containsEntry("serviceRating", 4)
        .containsEntry("comment", "Bác sĩ tận tâm")
        .containsKey("createdAt");
    var second =
        call(HttpMethod.POST, path, f.patientToken, Map.of("doctorRating", 1, "serviceRating", 1));
    assertThat(status(second)).isEqualTo(409);
    assertThat(code(second)).isEqualTo("FEEDBACK_EXISTS");
    assertThat(map(data(get(VISITS + "/me/" + visit, f.patientToken)).get("feedback")))
        .containsEntry("doctorRating", 5);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from visit_feedbacks f join medical_visits v on v.id = f.visit_id where v.public_id = ?::uuid",
                Integer.class,
                visit))
        .isEqualTo(1);
  }

  @Test
  void feedback_shouldRejectBadRatingsAndLongComments() {
    var f = new Fixture();
    String visit = f.openVisit(f.data.patientId());
    f.makeReady(visit);
    assertThat(status(post(visit + "/close", f.doctorToken, null))).isEqualTo(200);
    String path = VISITS + "/me/" + visit + "/feedback";

    for (var body :
        List.of(
            Map.<String, Object>of("doctorRating", 0, "serviceRating", 3),
            Map.<String, Object>of("doctorRating", 3, "serviceRating", 6),
            Map.<String, Object>of("serviceRating", 3),
            Map.<String, Object>of(
                "doctorRating", 3, "serviceRating", 3, "comment", "x".repeat(1001)))) {
      var response = call(HttpMethod.POST, path, f.patientToken, body);
      assertThat(status(response)).as(body.toString()).isEqualTo(400);
      assertThat(code(response)).isEqualTo("VALIDATION_ERROR");
    }
    assertThat(
            status(
                call(
                    HttpMethod.POST,
                    path,
                    f.patientToken,
                    Map.of("doctorRating", 3, "serviceRating", 3, "comment", "x".repeat(1000)))))
        .isEqualTo(201);
  }

  @Test
  void adminFeedbackList_shouldFilterByDoctorAndClinic_withAverages() {
    var f = new Fixture();
    String first = f.openVisit(f.data.patientId());
    String second = f.openVisit(f.secondPatient());
    for (String visit : List.of(first, second)) {
      f.makeReady(visit);
      assertThat(status(post(visit + "/close", f.doctorToken, null))).isEqualTo(200);
    }
    String firstPatientToken = f.patientToken;
    assertThat(
            status(
                call(
                    HttpMethod.POST,
                    VISITS + "/me/" + first + "/feedback",
                    firstPatientToken,
                    Map.of("doctorRating", 5, "serviceRating", 4, "comment", "Tốt"))))
        .isEqualTo(201);
    assertThat(
            status(
                call(
                    HttpMethod.POST,
                    VISITS + "/me/" + second + "/feedback",
                    f.secondPatientToken,
                    Map.of("doctorRating", 4, "serviceRating", 2))))
        .isEqualTo(201);

    String filter = "?doctorId=" + f.data.doctorId() + "&clinicId=" + f.data.clinicId();
    var list = get("/api/v1/visit-feedbacks" + filter + "&sort=-createdAt", f.adminToken);
    assertThat(status(list)).isEqualTo(200);
    var items = maps(list.getBody().get("data"));
    assertThat(items).hasSize(2);
    assertThat(items.get(0))
        .containsEntry("doctorId", (int) f.data.doctorId())
        .containsEntry("doctorName", "Test doctor")
        .containsEntry("clinicName", "Test clinic")
        .containsKey("visitCode")
        .containsKey("patientName");
    assertThat(map(list.getBody().get("meta"))).containsEntry("totalElements", 2);

    var summary = data(get("/api/v1/visit-feedbacks/summary" + filter, f.adminToken));
    assertThat(summary).containsEntry("count", 2);
    assertThat(((Number) summary.get("averageDoctorRating")).doubleValue()).isEqualTo(4.5);
    assertThat(((Number) summary.get("averageServiceRating")).doubleValue()).isEqualTo(3.0);

    var none =
        data(
            get(
                "/api/v1/visit-feedbacks/summary?doctorId=" + f.data.secondDoctorId(),
                f.adminToken));
    assertThat(none).containsEntry("count", 0);
    assertThat(none.get("averageDoctorRating")).isNull();
    assertThat(
            maps(
                get("/api/v1/visit-feedbacks?doctorId=" + f.data.secondDoctorId(), f.adminToken)
                    .getBody()
                    .get("data")))
        .isEmpty();
    assertThat(status(get("/api/v1/visit-feedbacks", f.patientToken))).isEqualTo(403);
    assertThat(status(get("/api/v1/visit-feedbacks/summary", f.doctorToken))).isEqualTo(403);
  }

  // ---- fixtures and helpers ------------------------------------------------------------------

  private int eventsOf(String visit) {
    return (int)
        events.completed.stream().filter(e -> e.visitPublicId().toString().equals(visit)).count();
  }

  private String visitStatus(String visit) {
    return jdbc.queryForObject(
        "select status from medical_visits where public_id = ?::uuid", String.class, visit);
  }

  private static String text(byte[] pdf) throws Exception {
    assertThat(new String(pdf, 0, 4)).isEqualTo("%PDF");
    PdfReader reader = new PdfReader(new ByteArrayInputStream(pdf));
    StringBuilder all = new StringBuilder();
    PdfTextExtractor extractor = new PdfTextExtractor(reader);
    for (int page = 1; page <= reader.getNumberOfPages(); page++) {
      all.append(extractor.getTextFromPage(page)).append('\n');
    }
    return all.toString();
  }

  /** One doctor at one clinic with an account for every role the tests need. */
  private final class Fixture {
    final ScheduleTestData data = ScheduleTestData.create(jdbc);
    final String password = data.password();
    final long receptionistId = staff("reception", true);
    final long serviceId =
        jdbc.queryForObject(
            "insert into medical_services (public_id, name, price, duration_minutes)"
                + " values (?, 'Khám lẻ', 100000, 20) returning id",
            Long.class,
            UUID.randomUUID());
    final long scheduleId =
        data.schedule(
            data.doctorId(),
            data.roomId(),
            "MORNING",
            data.start(),
            data.start().plusSeconds(14400),
            "OPEN");
    final String doctorToken = login(data.doctorUsername());
    final String otherDoctorToken = login(usernameOfDoctor(data.secondDoctorId()));
    final String patientToken = login(patientAccount(data.patientId()));
    final String adminToken = login(admin());
    final String staffToken = login(usernameOfStaff(staff("clinic", true)));
    final String outsiderToken = login(usernameOfStaff(staff("outsider", false)));
    String secondPatientToken;
    int appointments;

    long secondPatient() {
      long patient =
          jdbc.queryForObject(
              """
              insert into patients (public_id, full_name, date_of_birth, gender, identity_type,
                identity_number, identity_issuer, phone, address)
              values (?, 'Second patient', '1990-01-01', 'FEMALE', 'CCCD', ?, 'VN', '0900000001', 'Addr')
              returning id
              """,
              Long.class,
              UUID.randomUUID(),
              UUID.randomUUID().toString().substring(0, 12));
      secondPatientToken = login(patientAccount(patient));
      return patient;
    }

    private String patientAccount(long patientId) {
      String username = "patient_" + UUID.randomUUID().toString().substring(0, 8);
      long user = ScheduleTestData.user(jdbc, username, password, "PATIENT");
      jdbc.update(
          "update patients set user_id = ?, full_name = ? where id = ?",
          user,
          "Nguyễn Văn Đạt",
          patientId);
      return username;
    }

    private String admin() {
      String username = "admin_" + UUID.randomUUID().toString().substring(0, 8);
      ScheduleTestData.user(jdbc, username, password, "ADMIN");
      return username;
    }

    private String usernameOfDoctor(long doctorId) {
      return jdbc.queryForObject(
          "select u.username from users u join doctors d on d.user_id = u.id where d.id = ?",
          String.class,
          doctorId);
    }

    private String usernameOfStaff(long staffId) {
      return jdbc.queryForObject(
          "select u.username from users u join staffs s on s.user_id = u.id where s.id = ?",
          String.class,
          staffId);
    }

    private long staff(String prefix, boolean atClinic) {
      String username = prefix + "_" + UUID.randomUUID().toString().substring(0, 8);
      long user = ScheduleTestData.user(jdbc, username, data.password(), "MEDICAL_STAFF");
      long id =
          jdbc.queryForObject(
              "insert into staffs (public_id, user_id, name, status) values (?, ?, ?, 'WORKING') returning id",
              Long.class,
              UUID.randomUUID(),
              user,
              prefix);
      if (atClinic) {
        jdbc.update(
            "insert into clinic_staffs (clinic_id, staff_id) values (?, ?)", data.clinicId(), id);
      }
      return id;
    }

    /** A schedule of the doctor on a future day, with the given number of general visits. */
    LocalDate followupDay(int daysAhead, int capacity) {
      LocalDate day = LocalDate.now(ZONE).plusDays(daysAhead);
      Long shiftId =
          jdbc.queryForObject("select id from shifts where code = 'MORNING'", Long.class);
      schedules.create(
          new SaveScheduleRequest(
              data.doctorId(),
              data.specialtyId(),
              data.clinicId(),
              data.roomId(),
              shiftId,
              day,
              capacity,
              Math.min(capacity, 8)));
      return day;
    }

    List<Instant> windows(String visit, LocalDate day) {
      var response = get(VISITS + "/" + visit + "/followup/availability?date=" + day, doctorToken);
      assertThat(status(response)).isEqualTo(200);
      return maps(response.getBody().get("data")).stream()
          .map(w -> Instant.parse((String) w.get("startAt")))
          .toList();
    }

    Instant firstWindow(String visit, LocalDate day) {
      List<Instant> windows = windows(visit, day);
      assertThat(windows).isNotEmpty();
      return windows.getFirst();
    }

    /** A received visit of the patient, in progress with the fixture doctor, on the service. */
    String openVisit(long patientId) {
      long appointment =
          data.appointment(
              scheduleId, data.start().plusSeconds(1200L * appointments++), 20, "CHECKED_IN");
      jdbc.update(
          "update appointments set service_id = ?, patient_id = ? where id = ?",
          serviceId,
          patientId,
          appointment);
      return jdbc.queryForObject(
          """
          insert into medical_visits (public_id, code, patient_id, appointment_id,
            received_by_staff_id, received_at, status, primary_doctor_id)
          values (?, ?, ?, ?, ?, ?, 'IN_PROGRESS', ?) returning public_id::text
          """,
          String.class,
          UUID.randomUUID(),
          "PTN_" + UUID.randomUUID().toString().substring(0, 20),
          patientId,
          appointment,
          receptionistId,
          Timestamp.from(Instant.now().minus(1, ChronoUnit.HOURS)),
          data.doctorId());
    }

    String addOrder(String visit, String name) {
      return addOrder(visit, name, 0);
    }

    private String addOrder(String visit, String name, int price) {
      String item =
          jdbc.queryForObject(
              "insert into medical_items (public_id, name, price, type, active, created_at, updated_at)"
                  + " values (?, ?, ?, 'LAB', true, now(), now()) returning public_id::text",
              String.class,
              UUID.randomUUID(),
              name,
              price);
      var created =
          call(
              HttpMethod.POST,
              VISITS + "/" + visit + "/orders",
              doctorToken,
              Map.of("itemPublicId", item));
      assertThat(status(created)).isEqualTo(201);
      return (String) data(created).get("publicId");
    }

    /** Verified result, issued summary and the base fee paid: nothing is missing any more. */
    void makeReady(String visit) {
      verifiedOrder(visit, 0);
      issueSummary(visit);
      collect(visit, "100000");
    }

    void verifiedOrder(String visit, int price) {
      String order =
          addOrder(visit, "Xét nghiệm " + UUID.randomUUID().toString().substring(0, 6), price);
      String result = "/api/v1/medical-orders/" + order + "/result";
      assertThat(
              status(
                  call(HttpMethod.PUT, result, doctorToken, Map.of("resultText", "Bình thường"))))
          .isEqualTo(200);
      assertThat(status(call(HttpMethod.POST, result + "/verify", doctorToken, null)))
          .isEqualTo(200);
    }

    void issueSummary(String visit) {
      assertThat(
              status(
                  call(
                      HttpMethod.PUT,
                      VISITS + "/" + visit + "/summary",
                      doctorToken,
                      Map.of(
                          "finalDiagnosis",
                          "Viêm họng",
                          "conclusion",
                          "Nghỉ ngơi, uống nhiều nước"))))
          .isEqualTo(200);
      assertThat(
              status(
                  call(
                      HttpMethod.POST, VISITS + "/" + visit + "/summary/issue", doctorToken, null)))
          .isEqualTo(200);
    }

    /** Makes the visit's appointment a booking of an employee under a corporate contract. */
    ScheduleTestData.CorporateMember putUnderContract(String visit, String agreedPrice) {
      var member = data.corporateMember(agreedPrice);
      jdbc.update(
          "update appointments set contract_member_id = ?, price_snapshot = ? where id = ?",
          member.id(),
          new BigDecimal(agreedPrice),
          appointmentOf(visit));
      return member;
    }

    private long appointmentOf(String visit) {
      return jdbc.queryForObject(
          "select appointment_id from medical_visits where public_id = ?::uuid", Long.class, visit);
    }

    /** The counter collected money for the visit, on its open invoice when it has one. */
    void collect(String visit, String amount) {
      String reference = UUID.randomUUID().toString().replace("-", "");
      long appointment = appointmentOf(visit);
      var open =
          jdbc.queryForList(
              "select id from invoices where appointment_id = ? order by id",
              Long.class,
              appointment);
      long invoice =
          open.isEmpty()
              ? jdbc.queryForObject(
                  "insert into invoices (public_id, code, appointment_id, buyer_name_snapshot,"
                      + " subtotal, total_amount) values (?, ?, ?, 'Test patient', 0, 0)"
                      + " returning id",
                  Long.class,
                  UUID.randomUUID(),
                  "HD-" + reference,
                  appointment)
              : open.getFirst();
      jdbc.update(
          "insert into payments (public_id, receipt_code, invoice_id, kind, method, amount, status, idempotency_key, paid_at)"
              + " values (?, ?, ?, 'SETTLEMENT', 'CASH', ?, 'SUCCEEDED', ?, now())",
          UUID.randomUUID(),
          "PT-" + reference,
          invoice,
          new BigDecimal(amount),
          reference);
    }
  }

  private String login(String username) {
    var response =
        call(
            HttpMethod.POST,
            "/api/v1/auth/login",
            null,
            Map.of("username", username, "password", "schedule-test-password"));
    assertThat(status(response)).isEqualTo(200);
    return (String) data(response).get("accessToken");
  }

  private ResponseEntity<Map<String, Object>> get(String path, String token) {
    return call(HttpMethod.GET, path.startsWith("/") ? path : VISITS + "/" + path, token, null);
  }

  /** POST under {@code /medical-visits/}. */
  private ResponseEntity<Map<String, Object>> post(String path, String token, Object body) {
    return call(HttpMethod.POST, VISITS + "/" + path, token, body);
  }

  private ResponseEntity<Map<String, Object>> call(
      HttpMethod method, String path, String token, Object body) {
    return restTemplate.exchange(
        path, method, new HttpEntity<>(body, auth(token)), new ParameterizedTypeReference<>() {});
  }

  private static HttpHeaders auth(String token) {
    HttpHeaders headers = new HttpHeaders();
    if (token != null) {
      headers.setBearerAuth(token);
    }
    return headers;
  }

  private static int status(ResponseEntity<?> response) {
    return response.getStatusCode().value();
  }

  private static String code(ResponseEntity<Map<String, Object>> response) {
    return (String) response.getBody().get("code");
  }

  private static Map<String, Object> data(ResponseEntity<Map<String, Object>> response) {
    return map(response.getBody().get("data"));
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> map(Object json) {
    return (Map<String, Object>) json;
  }

  @SuppressWarnings("unchecked")
  private static List<Map<String, Object>> maps(Object json) {
    return (List<Map<String, Object>>) json;
  }
}

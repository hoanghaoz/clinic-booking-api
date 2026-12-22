package com.se100.clinic.examination;

import static org.assertj.core.api.Assertions.assertThat;

import com.se100.clinic.AbstractIntegrationTest;
import com.se100.clinic.ScheduleTestData;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/**
 * Orders, results, summary and prescription of a visit (EXAM-04..07) over real HTTP, JWT and
 * PostgreSQL: the extra order and its fee, the result life (DRAFT, VERIFIED, RELEASED) with the
 * correction trail, the result summary and the prescription.
 */
@TestPropertySource(
    properties = {
      "app.security.jwt.enabled=true",
      "app.security.jwt.secret=test-only-random-key-0123456789-abcdef"
    })
class ClinicalIntegrationTest extends AbstractIntegrationTest {

  private static final String VISITS = "/api/v1/medical-visits";
  private static final String ORDERS = "/api/v1/medical-orders";

  @Autowired private JdbcTemplate jdbc;

  /** A doctor with a shift, a receptionist, staff of the clinic and staff of nowhere. */
  private final class Fixture {
    final ScheduleTestData data = ScheduleTestData.create(jdbc);
    final long receptionistId = staff("reception", true);
    final long roomStaffId = staff("room", true);
    final long outsiderId = staff("outsider", false);
    final long scheduleId =
        data.schedule(
            data.doctorId(),
            data.roomId(),
            "MORNING",
            data.start(),
            data.start().plusSeconds(14400),
            "OPEN");
    final String doctorToken = login(data.doctorUsername());
    final String otherDoctorToken = login(otherDoctorUsername());
    String roomStaffToken;
    String outsiderToken;
    int appointments;

    Fixture() {
      roomStaffToken = login(usernameOfStaff(roomStaffId));
      outsiderToken = login(usernameOfStaff(outsiderId));
    }

    private String otherDoctorUsername() {
      return jdbc.queryForObject(
          "select u.username from users u join doctors d on d.user_id = u.id where d.id = ?",
          String.class,
          data.secondDoctorId());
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

    /** A received visit of the fixture patient in the doctor's shift; returns its public id. */
    String visit(String status, Long primaryDoctorId) {
      long appointment =
          data.appointment(
              scheduleId, data.start().plusSeconds(1200L * appointments++), 20, "CHECKED_IN");
      return jdbc.queryForObject(
          """
          insert into medical_visits (public_id, code, patient_id, appointment_id,
            received_by_staff_id, received_at, status, primary_doctor_id)
          values (?, ?, ?, ?, ?, ?, ?, ?) returning public_id::text
          """,
          String.class,
          UUID.randomUUID(),
          "PTN_" + UUID.randomUUID().toString().substring(0, 20),
          data.patientId(),
          appointment,
          receptionistId,
          Timestamp.from(Instant.now().minus(1, ChronoUnit.HOURS)),
          status,
          primaryDoctorId);
    }

    String openVisit() {
      return visit("IN_PROGRESS", data.doctorId());
    }
  }

  // ---- helpers -------------------------------------------------------------------------------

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

  private ResponseEntity<Map<String, Object>> call(
      HttpMethod method, String path, String token, Object body) {
    HttpHeaders headers = new HttpHeaders();
    if (token != null) {
      headers.setBearerAuth(token);
    }
    return restTemplate.exchange(
        path, method, new HttpEntity<>(body, headers), new ParameterizedTypeReference<>() {});
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> data(ResponseEntity<Map<String, Object>> response) {
    return (Map<String, Object>) response.getBody().get("data");
  }

  @SuppressWarnings("unchecked")
  private static List<Map<String, Object>> list(ResponseEntity<Map<String, Object>> response) {
    return (List<Map<String, Object>>) response.getBody().get("data");
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> map(Object json) {
    return (Map<String, Object>) json;
  }

  @SuppressWarnings("unchecked")
  private static List<Map<String, Object>> maps(Object json) {
    return (List<Map<String, Object>>) json;
  }

  private static int status(ResponseEntity<?> response) {
    return response.getStatusCode().value();
  }

  private static String code(ResponseEntity<Map<String, Object>> response) {
    return (String) response.getBody().get("code");
  }

  /** A catalog item; returns its public id. */
  private String item(String name, String price, boolean active) {
    return jdbc.queryForObject(
        """
        insert into medical_items (public_id, name, price, type, active, instruction,
          created_at, updated_at)
        values (?, ?, ?, 'LAB', ?, 'Nhịn ăn 6 giờ', now(), now()) returning public_id::text
        """,
        String.class,
        UUID.randomUUID(),
        name + " " + UUID.randomUUID().toString().substring(0, 6),
        new BigDecimal(price),
        active);
  }

  private ResponseEntity<Map<String, Object>> addOrder(String token, String visit, String item) {
    return call(
        HttpMethod.POST, VISITS + "/" + visit + "/orders", token, Map.of("itemPublicId", item));
  }

  /** Orders an item as the doctor and returns the order's public id. */
  private String order(Fixture f, String visit, String item) {
    var response = addOrder(f.doctorToken, visit, item);
    assertThat(status(response)).isEqualTo(201);
    return (String) data(response).get("publicId");
  }

  private static Map<String, Object> result() {
    return Map.of(
        "resultText",
        "Không thấy bất thường",
        "values",
        List.of(
            Map.of("name", "Hồng cầu", "value", "4.5", "unit", "T/L", "referenceRange", "3.8-5.5")),
        "files",
        List.of(Map.of("name", "phim.pdf", "url", "https://files.example/phim.pdf")));
  }

  private ResponseEntity<Map<String, Object>> putResult(String token, String order, Object body) {
    return call(HttpMethod.PUT, ORDERS + "/" + order + "/result", token, body);
  }

  private String visitOfOrder(String orderPublicId) {
    return jdbc.queryForObject(
        "select mv.public_id::text from medical_orders mo join medical_visits mv on mv.id = mo.visit_id"
            + " where mo.public_id = ?::uuid",
        String.class,
        orderPublicId);
  }

  private long visitId(String publicId) {
    return jdbc.queryForObject(
        "select id from medical_visits where public_id = ?::uuid", Long.class, publicId);
  }

  private int count(String sql, Object... args) {
    return jdbc.queryForObject(sql, Integer.class, args);
  }

  // ---- EXAM-04: chỉ định thêm ---------------------------------------------------------------

  @Test
  void deferPreservesTheOrderAndRecordsPreparationViolationOnce() {
    var f = new Fixture();
    String visit = f.openVisit();
    String order = order(f, visit, item("Xét nghiệm cần chuẩn bị", "250000", true));
    String path = ORDERS + "/" + order + "/defer";
    assertThat(status(call(HttpMethod.POST, path, f.doctorToken, Map.of("reason", " "))))
        .isEqualTo(400);
    String reason = "Bệnh nhân chưa nhịn ăn";
    var deferred = call(HttpMethod.POST, path, f.doctorToken, Map.of("reason", reason));
    assertThat(status(deferred)).isEqualTo(200);
    assertThat(data(deferred))
        .containsEntry("status", "DEFERRED")
        .containsEntry("deferredReason", reason);
    assertThat(data(call(HttpMethod.POST, path, f.doctorToken, Map.of("reason", "Lý do mới"))))
        .containsEntry("deferredReason", reason);
    assertThat(
            jdbc.queryForObject(
                """
        select count(*) from patient_violations v join medical_orders mo on mo.id = v.medical_order_id
        where mo.public_id = ? and v.type = 'PREPARATION_NOT_FOLLOWED' and v.description = ?
        """,
                Integer.class,
                UUID.fromString(order),
                reason))
        .isEqualTo(1);
  }

  @Test
  void addOrder_shouldCreateTheOrderAndPutTheFeeOnAnInvoice() {
    var f = new Fixture();
    String visit = f.openVisit();
    String item = item("Xét nghiệm H.Pylori", "250000", true);

    var response = addOrder(f.doctorToken, visit, item);

    assertThat(status(response)).isEqualTo(201);
    assertThat(data(response))
        .containsEntry("source", "ADDITIONAL")
        .containsEntry("status", "ORDERED")
        .containsEntry("unitPrice", 250000.0);
    long visitId = visitId(visit);
    assertThat(count("select count(*) from medical_orders where visit_id = ?", visitId))
        .isEqualTo(1);
    var invoice =
        jdbc.queryForMap(
            """
            select i.status, i.subtotal, i.total_amount, ii.type, ii.line_total, ii.charge_key
            from invoices i join invoice_items ii on ii.invoice_id = i.id
            join appointments a on a.id = i.appointment_id
            join medical_visits mv on mv.appointment_id = a.id
            where mv.id = ?
            """,
            visitId);
    assertThat(invoice).containsEntry("status", "DRAFT").containsEntry("type", "ADDITIONAL");
    assertThat((BigDecimal) invoice.get("total_amount")).isEqualByComparingTo("250000");
    assertThat((BigDecimal) invoice.get("subtotal")).isEqualByComparingTo("250000");
    assertThat((String) invoice.get("charge_key")).startsWith("ORDER:");
  }

  @Test
  void addOrder_shouldNotCreateASecondOrderOrFee_whenSentTwice() {
    var f = new Fixture();
    String visit = f.openVisit();
    String item = item("Chụp CT", "900000", true);

    assertThat(status(addOrder(f.doctorToken, visit, item))).isEqualTo(201);
    var again = addOrder(f.doctorToken, visit, item);

    assertThat(status(again)).isEqualTo(409);
    assertThat(code(again)).isEqualTo("ORDER_ITEM_DUPLICATED");
    long visitId = visitId(visit);
    assertThat(count("select count(*) from medical_orders where visit_id = ?", visitId))
        .isEqualTo(1);
    assertThat(
            count(
                """
                select count(*) from invoice_items ii join medical_orders mo on mo.id = ii.medical_order_id
                where mo.visit_id = ?
                """,
                visitId))
        .isEqualTo(1);
  }

  @Test
  void addOrder_shouldNotChargeAnItemThatIsAlreadyInThePackage() {
    var f = new Fixture();
    String visit = f.openVisit();
    String item = item("Công thức máu", "120000", true);
    jdbc.update(
        """
        insert into medical_orders (public_id, code, visit_id, item_id, source, occurrence_no,
          item_name_snapshot, unit_price_snapshot, status, ordered_at)
        select ?, ?, ?, id, 'PACKAGE', 1, name, price, 'ORDERED', now()
        from medical_items where public_id = ?::uuid
        """,
        UUID.randomUUID(),
        "ORD-PKG-" + UUID.randomUUID().toString().substring(0, 8),
        visitId(visit),
        item);

    var response = addOrder(f.doctorToken, visit, item);

    assertThat(status(response)).isEqualTo(409);
    assertThat(code(response)).isEqualTo("ORDER_ITEM_DUPLICATED");
    assertThat(
            count(
                "select count(*) from invoice_items where medical_order_id in"
                    + " (select id from medical_orders where visit_id = ?)",
                visitId(visit)))
        .isZero();
  }

  @Test
  void addOrder_shouldRollBackTheOrder_whenTheFeeCannotBeSaved() {
    var f = new Fixture();
    String visit = f.openVisit();
    String item = item("Siêu âm", "300000", true);
    jdbc.execute(
        """
        create or replace function test_block_invoice_items() returns trigger as $$
        begin raise exception 'fee failed'; end $$ language plpgsql
        """);
    jdbc.execute(
        "create trigger test_block_invoice_items before insert on invoice_items"
            + " for each row execute function test_block_invoice_items()");
    try {
      var response = addOrder(f.doctorToken, visit, item);
      assertThat(status(response)).isEqualTo(500);
    } finally {
      jdbc.execute("drop trigger test_block_invoice_items on invoice_items");
      jdbc.execute("drop function test_block_invoice_items()");
    }

    assertThat(count("select count(*) from medical_orders where visit_id = ?", visitId(visit)))
        .isZero();
  }

  @Test
  void addOrder_shouldRejectBadItemsClosedVisitsAndOtherDoctors() {
    var f = new Fixture();
    String visit = f.openVisit();

    var unknown = addOrder(f.doctorToken, visit, UUID.randomUUID().toString());
    assertThat(status(unknown)).isEqualTo(404);
    assertThat(code(unknown)).isEqualTo("ORDER_ITEM_NOT_FOUND");

    var inactive = addOrder(f.doctorToken, visit, item("Cũ", "10000", false));
    assertThat(status(inactive)).isEqualTo(409);
    assertThat(code(inactive)).isEqualTo("ORDER_ITEM_INACTIVE");

    String closed = f.visit("COMPLETED", f.data.doctorId());
    var onClosed = addOrder(f.doctorToken, closed, item("Mới", "10000", true));
    assertThat(status(onClosed)).isEqualTo(409);
    assertThat(code(onClosed)).isEqualTo("VISIT_CLOSED");

    var foreign = addOrder(f.otherDoctorToken, visit, item("Khác", "10000", true));
    assertThat(status(foreign)).isEqualTo(403);
    assertThat(code(foreign)).isEqualTo("VISIT_NOT_ASSIGNED");

    assertThat(status(call(HttpMethod.POST, VISITS + "/" + visit + "/orders", null, Map.of())))
        .isEqualTo(401);
    assertThat(
            status(
                call(
                    HttpMethod.POST,
                    VISITS + "/" + visit + "/orders",
                    f.roomStaffToken,
                    Map.of("itemPublicId", UUID.randomUUID().toString()))))
        .isEqualTo(403);
    assertThat(
            status(
                call(HttpMethod.POST, VISITS + "/" + visit + "/orders", f.doctorToken, Map.of())))
        .isEqualTo(400);
  }

  // ---- EXAM-05: kết quả -----------------------------------------------------------------------

  @Test
  void result_shouldBeEnteredByClinicStaffAsDraftAndReadBackWithValuesAndFiles() {
    var f = new Fixture();
    String visit = f.openVisit();
    String order = order(f, visit, item("Công thức máu", "120000", true));

    var saved = putResult(f.roomStaffToken, order, result());

    assertThat(status(saved)).isEqualTo(200);
    assertThat(data(saved)).containsEntry("status", "COMPLETED");
    var stored = map(data(saved).get("result"));
    assertThat(stored)
        .containsEntry("status", "DRAFT")
        .containsEntry("text", "Không thấy bất thường");
    assertThat(maps(stored.get("values"))).hasSize(1);
    assertThat(maps(stored.get("values")).getFirst())
        .containsEntry("name", "Hồng cầu")
        .containsEntry("referenceRange", "3.8-5.5");
    assertThat(maps(stored.get("files")).getFirst()).containsEntry("name", "phim.pdf");
    assertThat(
            count(
                "select count(*) from medical_orders where public_id = ?::uuid"
                    + " and performed_by_staff_id = ?",
                order,
                f.roomStaffId))
        .isEqualTo(1);

    var listed = call(HttpMethod.GET, VISITS + "/" + visit + "/orders", f.doctorToken, null);
    assertThat(status(listed)).isEqualTo(200);
    assertThat(list(listed)).hasSize(1);
    assertThat(map(list(listed).getFirst().get("result"))).containsEntry("status", "DRAFT");
  }

  @Test
  void result_shouldBeRefusedForStaffOutsideTheClinicAndOtherRoles() {
    var f = new Fixture();
    String order = order(f, f.openVisit(), item("Siêu âm bụng", "200000", true));

    var outsider = putResult(f.outsiderToken, order, result());
    assertThat(status(outsider)).isEqualTo(403);
    assertThat(code(outsider)).isEqualTo("RESULT_NOT_PERMITTED");

    var otherDoctor = putResult(f.otherDoctorToken, order, result());
    assertThat(status(otherDoctor)).isEqualTo(403);
    assertThat(code(otherDoctor)).isEqualTo("VISIT_NOT_ASSIGNED");

    assertThat(status(putResult(null, order, result()))).isEqualTo(401);
    assertThat(
            count(
                "select count(*) from medical_orders where public_id = ?::uuid and result_status is not null",
                order))
        .isZero();
  }

  @Test
  void result_shouldRejectWrongFormats() {
    var f = new Fixture();
    String order = order(f, f.openVisit(), item("Điện tim", "80000", true));

    var empty = putResult(f.roomStaffToken, order, Map.of("resultText", "  "));
    assertThat(status(empty)).isEqualTo(400);
    assertThat(code(empty)).isEqualTo("RESULT_EMPTY");

    var badFile =
        putResult(
            f.roomStaffToken,
            order,
            Map.of("files", List.of(Map.of("name", "ketqua.exe", "url", "https://x.example/a"))));
    assertThat(status(badFile)).isEqualTo(400);
    assertThat(code(badFile)).isEqualTo("INVALID_RESULT_FILE");

    var blankValue =
        putResult(
            f.roomStaffToken, order, Map.of("values", List.of(Map.of("name", "", "value", "4.5"))));
    assertThat(status(blankValue)).isEqualTo(400);
    assertThat(code(blankValue)).isEqualTo("VALIDATION_ERROR");

    var unknown = putResult(f.roomStaffToken, UUID.randomUUID().toString(), result());
    assertThat(status(unknown)).isEqualTo(404);
    assertThat(code(unknown)).isEqualTo("ORDER_NOT_FOUND");
  }

  @Test
  void verify_shouldMoveADraftToVerified_andNeedAResultFirst() {
    var f = new Fixture();
    String order = order(f, f.openVisit(), item("Đường huyết", "50000", true));

    var missing =
        call(HttpMethod.POST, ORDERS + "/" + order + "/result/verify", f.doctorToken, null);
    assertThat(status(missing)).isEqualTo(409);
    assertThat(code(missing)).isEqualTo("RESULT_MISSING");

    putResult(f.roomStaffToken, order, result());
    var staffTry =
        call(HttpMethod.POST, ORDERS + "/" + order + "/result/verify", f.roomStaffToken, null);
    assertThat(status(staffTry)).isEqualTo(403);
    var foreign =
        call(HttpMethod.POST, ORDERS + "/" + order + "/result/verify", f.otherDoctorToken, null);
    assertThat(status(foreign)).isEqualTo(403);

    var verified =
        call(HttpMethod.POST, ORDERS + "/" + order + "/result/verify", f.doctorToken, null);
    assertThat(status(verified)).isEqualTo(200);
    assertThat(map(data(verified).get("result"))).containsEntry("status", "VERIFIED");
    assertThat(
            status(
                call(
                    HttpMethod.POST, ORDERS + "/" + order + "/result/verify", f.doctorToken, null)))
        .isEqualTo(200);

    // Staff editing a verified result sends it back to draft: it has to be verified again.
    putResult(f.roomStaffToken, order, Map.of("resultText", "Sửa lại"));
    var again =
        call(HttpMethod.GET, VISITS + "/" + visitOfOrder(order) + "/orders", f.doctorToken, null);
    assertThat(map(list(again).getFirst().get("result"))).containsEntry("status", "DRAFT");
  }

  // ---- EXAM-06: phiếu kết quả và tư vấn -------------------------------------------------------

  @Test
  void summary_shouldBlockUntilEveryResultIsVerified_thenReleaseThemAndLockTheResults() {
    var f = new Fixture();
    String visit = f.openVisit();
    String order = order(f, visit, item("Xét nghiệm nước tiểu", "70000", true));
    var draft =
        Map.<String, Object>of(
            "finalDiagnosis", "Viêm dạ dày", "conclusion", "Dùng thuốc 2 tuần, tái khám");
    assertThat(
            status(call(HttpMethod.PUT, VISITS + "/" + visit + "/summary", f.doctorToken, draft)))
        .isEqualTo(200);

    // 1. The ordered item has no result yet.
    var pending =
        call(HttpMethod.POST, VISITS + "/" + visit + "/summary/issue", f.doctorToken, null);
    assertThat(status(pending)).isEqualTo(409);
    assertThat(code(pending)).isEqualTo("RESULTS_PENDING");

    // 2. A draft result is still not enough.
    putResult(f.roomStaffToken, order, result());
    assertThat(
            code(
                call(
                    HttpMethod.POST, VISITS + "/" + visit + "/summary/issue", f.doctorToken, null)))
        .isEqualTo("RESULTS_PENDING");

    // 3. Verified: the summary can be issued and the result is released.
    call(HttpMethod.POST, ORDERS + "/" + order + "/result/verify", f.doctorToken, null);
    var issued =
        call(HttpMethod.POST, VISITS + "/" + visit + "/summary/issue", f.doctorToken, null);
    assertThat(status(issued)).isEqualTo(200);
    assertThat(data(issued)).containsEntry("status", "ISSUED");
    assertThat(
            count(
                "select count(*) from medical_orders where public_id = ?::uuid and result_status = 'RELEASED'"
                    + " and released_at is not null",
                order))
        .isEqualTo(1);

    // 4. An issued summary is read-only; a released result is never overwritten by staff.
    assertThat(code(call(HttpMethod.PUT, VISITS + "/" + visit + "/summary", f.doctorToken, draft)))
        .isEqualTo("SUMMARY_ISSUED");
    var staffEdit = putResult(f.roomStaffToken, order, Map.of("resultText", "Ghi đè"));
    assertThat(status(staffEdit)).isEqualTo(409);
    assertThat(code(staffEdit)).isEqualTo("RESULT_RELEASED");

    // 5. The doctor in charge can correct it; the old content stays in the trail.
    var corrected =
        putResult(f.doctorToken, order, Map.of("resultText", "Đính chính: có bất thường nhẹ"));
    assertThat(status(corrected)).isEqualTo(200);
    var result = map(data(corrected).get("result"));
    assertThat(result)
        .containsEntry("status", "RELEASED")
        .containsEntry("text", "Đính chính: có bất thường nhẹ");
    assertThat(maps(result.get("corrections"))).hasSize(1);
    assertThat(maps(result.get("corrections")).getFirst())
        .containsEntry("previousText", "Không thấy bất thường");
  }

  @Test
  void summary_shouldNeedADiagnosisAndAConclusion_andIgnoreDeferredOrders() {
    var f = new Fixture();
    String visit = f.openVisit();
    jdbc.update(
        """
        insert into medical_orders (public_id, code, visit_id, item_id, source, occurrence_no,
          item_name_snapshot, unit_price_snapshot, status, ordered_at)
        select ?, ?, ?, id, 'ADDITIONAL', 1, name, price, 'DEFERRED', now()
        from medical_items where public_id = ?::uuid
        """,
        UUID.randomUUID(),
        "ORD-DEF-" + UUID.randomUUID().toString().substring(0, 8),
        visitId(visit),
        item("Hoãn", "1000", true));

    var incomplete =
        call(HttpMethod.POST, VISITS + "/" + visit + "/summary/issue", f.doctorToken, null);
    assertThat(status(incomplete)).isEqualTo(400);
    assertThat(code(incomplete)).isEqualTo("SUMMARY_INCOMPLETE");

    call(
        HttpMethod.PUT,
        VISITS + "/" + visit + "/summary",
        f.doctorToken,
        Map.of("finalDiagnosis", "Khỏe", "conclusion", "Không cần điều trị"));
    var issued =
        call(HttpMethod.POST, VISITS + "/" + visit + "/summary/issue", f.doctorToken, null);
    assertThat(status(issued)).isEqualTo(200);

    var other = call(HttpMethod.GET, VISITS + "/" + visit + "/summary", f.otherDoctorToken, null);
    assertThat(status(other)).isEqualTo(403);
  }

  // ---- EXAM-07: đơn thuốc ---------------------------------------------------------------------

  private static Map<String, Object> drug(Object... overrides) {
    Map<String, Object> drug = new HashMap<>();
    drug.put("drugName", "Paracetamol 500mg");
    drug.put("dosage", "1 viên");
    drug.put("timesPerDay", 3);
    drug.put("days", 5);
    drug.put("quantity", 15);
    drug.put("unit", "viên");
    drug.put("instruction", "Uống sau ăn");
    for (int i = 0; i < overrides.length; i += 2) {
      drug.put((String) overrides[i], overrides[i + 1]);
    }
    return drug;
  }

  @Test
  void prescription_shouldBeSavedAsDraftWithAllergies_issuedAndThenReadOnly() {
    var f = new Fixture();
    String visit = f.openVisit();
    jdbc.update(
        """
        insert into patient_medical_histories (patient_id, type, description, recorded_at, updated_at)
        values (?, 'ALLERGY', 'Dị ứng penicillin', now(), now())
        """,
        f.data.patientId());
    String url = VISITS + "/" + visit + "/prescription";

    var empty = call(HttpMethod.POST, url + "/issue", f.doctorToken, null);
    assertThat(status(empty)).isEqualTo(409);
    assertThat(code(empty)).isEqualTo("PRESCRIPTION_EMPTY");

    var saved = call(HttpMethod.PUT, url, f.doctorToken, Map.of("items", List.of(drug())));
    assertThat(status(saved)).isEqualTo(200);
    assertThat(data(saved)).containsEntry("status", "DRAFT");
    assertThat(maps(data(saved).get("items")).getFirst())
        .containsEntry("drugName", "Paracetamol 500mg")
        .containsEntry("timesPerDay", 3)
        .containsEntry("quantity", 15);
    assertThat(maps(data(saved).get("allergies")))
        .extracting(a -> a.get("description"))
        .containsExactly("Dị ứng penicillin");

    var issued = call(HttpMethod.POST, url + "/issue", f.doctorToken, null);
    assertThat(status(issued)).isEqualTo(200);
    assertThat(data(issued)).containsEntry("status", "ISSUED");
    assertThat(data(issued).get("prescribedAt")).isNotNull();

    var edit = call(HttpMethod.PUT, url, f.doctorToken, Map.of("items", List.of(drug())));
    assertThat(status(edit)).isEqualTo(409);
    assertThat(code(edit)).isEqualTo("PRESCRIPTION_ISSUED");
  }

  @Test
  void prescription_shouldRejectEmptyOrIncompleteDrugs_andOtherDoctors() {
    var f = new Fixture();
    String visit = f.openVisit();
    String url = VISITS + "/" + visit + "/prescription";

    for (Object body :
        List.of(
            Map.of("items", List.of()),
            Map.of("items", List.of(drug("dosage", ""))),
            Map.of("items", List.of(drug("quantity", 0))),
            Map.of("items", List.of(drug("quantity", -2))),
            Map.of("items", List.of(drug("timesPerDay", null))),
            Map.of("items", List.of(drug("days", 0))))) {
      var response = call(HttpMethod.PUT, url, f.doctorToken, body);
      assertThat(status(response)).as(body.toString()).isEqualTo(400);
      assertThat(code(response)).isEqualTo("VALIDATION_ERROR");
    }
    assertThat(
            status(call(HttpMethod.PUT, url, f.otherDoctorToken, Map.of("items", List.of(drug())))))
        .isEqualTo(403);
    assertThat(status(call(HttpMethod.GET, url, f.otherDoctorToken, null))).isEqualTo(403);
  }

  @Test
  void clinicalNotes_shouldNotWipeThePrescriptionOrSummaryWrittenWithSql() {
    var f = new Fixture();
    String visit = f.openVisit();
    call(
        HttpMethod.PUT,
        VISITS + "/" + visit + "/prescription",
        f.doctorToken,
        Map.of("items", List.of(drug())));
    call(
        HttpMethod.PUT,
        VISITS + "/" + visit + "/summary",
        f.doctorToken,
        Map.of("finalDiagnosis", "Viêm họng", "conclusion", "Nghỉ ngơi"));
    var visitDetail = call(HttpMethod.GET, VISITS + "/" + visit, f.doctorToken, null);
    Object version = data(visitDetail).get("version");

    var saved =
        call(
            HttpMethod.PUT,
            VISITS + "/" + visit + "/examination",
            f.doctorToken,
            Map.of("version", version, "symptoms", "Ho"));
    assertThat(status(saved)).isEqualTo(200);

    var prescription =
        call(HttpMethod.GET, VISITS + "/" + visit + "/prescription", f.doctorToken, null);
    assertThat(maps(data(prescription).get("items"))).hasSize(1);
    var summary = call(HttpMethod.GET, VISITS + "/" + visit + "/summary", f.doctorToken, null);
    assertThat(data(summary)).containsEntry("finalDiagnosis", "Viêm họng");
  }

  // ---- EXAM-09: đóng hồ sơ khám và quyết toán -----------------------------------------------

  /** Money the counter collected for the visit's appointment, as a settlement payment. */
  private void collect(String visit, String amount) {
    String reference = UUID.randomUUID().toString().replace("-", "");
    long appointment =
        jdbc.queryForObject(
            "select appointment_id from medical_visits where public_id = ?::uuid",
            Long.class,
            visit);
    long invoice =
        jdbc.queryForObject(
            """
            insert into invoices (public_id, code, appointment_id, buyer_name_snapshot, subtotal,
              total_amount)
            values (?, ?, ?, 'Test patient', 0, 0) returning id
            """,
            Long.class,
            UUID.randomUUID(),
            "HD-" + reference,
            appointment);
    jdbc.update(
        """
        insert into payments (public_id, receipt_code, invoice_id, kind, method, amount, status,
          idempotency_key, paid_at)
        values (?, ?, ?, 'SETTLEMENT', 'CASH', ?, 'SUCCEEDED', ?, now())
        """,
        UUID.randomUUID(),
        "PT-" + reference,
        invoice,
        new BigDecimal(amount),
        reference);
  }

  /** Amounts come as JSON numbers of any scale, so they are compared by value. */
  private static void assertAmounts(
      Map<String, Object> body,
      long baseFee,
      long additionalFees,
      long totalFee,
      long collected,
      long amountDue,
      long amountToReturn) {
    var expected =
        Map.of(
            "baseFee", baseFee,
            "additionalFees", additionalFees,
            "totalFee", totalFee,
            "collected", collected,
            "amountDue", amountDue,
            "amountToReturn", amountToReturn);
    expected.forEach(
        (name, value) ->
            assertThat(new BigDecimal(String.valueOf(body.get(name))))
                .as(name)
                .isEqualByComparingTo(BigDecimal.valueOf(value)));
  }

  private ResponseEntity<Map<String, Object>> settlement(String token, String visit) {
    return call(HttpMethod.GET, VISITS + "/" + visit + "/settlement", token, null);
  }

  /** The doctor saves and issues the result & advice summary, which also releases the results. */
  private void issueSummary(Fixture f, String visit) {
    assertThat(
            status(
                call(
                    HttpMethod.PUT,
                    VISITS + "/" + visit + "/summary",
                    f.doctorToken,
                    Map.of("finalDiagnosis", "Viêm họng", "conclusion", "Nghỉ ngơi"))))
        .isEqualTo(200);
    assertThat(
            status(
                call(
                    HttpMethod.POST, VISITS + "/" + visit + "/summary/issue", f.doctorToken, null)))
        .isEqualTo(200);
  }

  private static List<String> missingCodes(ResponseEntity<Map<String, Object>> response) {
    return maps(response.getBody().get("missing")).stream()
        .map(item -> (String) item.get("code"))
        .toList();
  }

  private ResponseEntity<Map<String, Object>> close(String token, String visit) {
    return call(HttpMethod.POST, VISITS + "/" + visit + "/close", token, null);
  }

  private String visitStatus(String visit) {
    return jdbc.queryForObject(
        "select status from medical_visits where public_id = ?::uuid", String.class, visit);
  }

  private String appointmentStatusOf(String visit) {
    return jdbc.queryForObject(
        """
        select a.status from appointments a join medical_visits mv on mv.appointment_id = a.id
        where mv.public_id = ?::uuid
        """,
        String.class,
        visit);
  }

  @Test
  void settlement_shouldShowWhatTheVisitCostsAndWhatIsLeftToPay() {
    var f = new Fixture();
    String visit = f.openVisit();
    order(f, visit, item("Xét nghiệm máu", "250000", true));
    collect(visit, "30000");

    var response = settlement(f.doctorToken, visit);

    assertThat(status(response)).isEqualTo(200);
    var body = data(response);
    assertAmounts(body, 100000, 250000, 350000, 30000, 320000, 0);
    assertThat(body).containsEntry("outcome", "DUE");
    // The internal appointment id is not part of the answer.
    assertThat(body).doesNotContainKey("appointmentId");
  }

  @Test
  void settlement_shouldBeRefusedToAnotherDoctor() {
    var f = new Fixture();
    String visit = f.openVisit();

    assertThat(status(settlement(f.otherDoctorToken, visit))).isEqualTo(403);
    assertThat(status(settlement(f.roomStaffToken, visit))).isEqualTo(403);
    assertThat(status(settlement(null, visit))).isEqualTo(401);
  }

  @Test
  void settlement_shouldStillBeReadable_afterTheVisitIsClosed() {
    var f = new Fixture();
    String visit = f.openVisit();
    issueSummary(f, visit);
    collect(visit, "100000");
    assertThat(status(close(f.doctorToken, visit))).isEqualTo(200);

    assertThat(data(settlement(f.doctorToken, visit))).containsEntry("outcome", "SETTLED");
  }

  @Test
  void close_shouldRefuseAndKeepTheVisitOpen_whenMoneyIsStillDue() {
    var f = new Fixture();
    String visit = f.openVisit();
    issueSummary(f, visit);

    var response = close(f.doctorToken, visit);

    assertThat(status(response)).isEqualTo(409);
    assertThat(code(response)).isEqualTo("VISIT_NOT_READY");
    assertThat(missingCodes(response)).containsExactly("UNSETTLED");
    assertThat(visitStatus(visit)).isEqualTo("IN_PROGRESS");
    assertThat(appointmentStatusOf(visit)).isEqualTo("CHECKED_IN");
  }

  @Test
  void close_shouldCompleteTheVisitAndTheAppointment_whenEverythingIsPaid() {
    var f = new Fixture();
    String visit = f.openVisit();
    issueSummary(f, visit);
    collect(visit, "100000");

    var response = close(f.doctorToken, visit);

    assertThat(status(response)).isEqualTo(200);
    assertThat(data(response)).containsEntry("status", "COMPLETED").containsKey("completedAt");
    assertThat(map(data(response).get("settlement"))).containsEntry("outcome", "SETTLED");
    assertThat(visitStatus(visit)).isEqualTo("COMPLETED");
    assertThat(
            count(
                "select count(*) from medical_visits where public_id = ?::uuid"
                    + " and completed_at is not null",
                visit))
        .isEqualTo(1);
    assertThat(appointmentStatusOf(visit)).isEqualTo("COMPLETED");
    assertThat(
            count(
                """
                select count(*) from invoices i join medical_visits mv
                  on mv.appointment_id = i.appointment_id
                where mv.public_id = ?::uuid and i.status = 'ISSUED' and i.issued_at is not null
                """,
                visit))
        .isEqualTo(1);
    assertThat(
            count(
                """
                select count(*) from appointment_histories h
                join medical_visits mv on mv.appointment_id = h.appointment_id
                where mv.public_id = ?::uuid and h.action = 'COMPLETED'
                  and h.old_status = 'CHECKED_IN' and h.new_status = 'COMPLETED'
                """,
                visit))
        .isEqualTo(1);
  }

  /** The clinic holds more than the total: the visit closes and the excess is reported. */
  @Test
  void close_shouldComplete_whenMoreWasCollectedThanTheTotal() {
    var f = new Fixture();
    String visit = f.openVisit();
    issueSummary(f, visit);
    collect(visit, "150000");

    var response = close(f.doctorToken, visit);

    assertThat(status(response)).isEqualTo(200);
    var settlement = map(data(response).get("settlement"));
    assertAmounts(settlement, 100000, 0, 100000, 150000, 0, 50000);
    assertThat(settlement).containsEntry("outcome", "REFUND_DUE");
    assertThat(visitStatus(visit)).isEqualTo("COMPLETED");
  }

  /** A fee ordered after the base price was paid makes the visit owe money again. */
  @Test
  void close_shouldRefuse_whenAnExtraOrderWasAddedAfterThePayment() {
    var f = new Fixture();
    String visit = f.openVisit();
    collect(visit, "100000");
    issueSummary(f, visit);
    String extra = order(f, visit, item("Siêu âm", "250000", true));

    var refused = close(f.doctorToken, visit);

    assertThat(status(refused)).isEqualTo(409);
    assertThat(code(refused)).isEqualTo("VISIT_NOT_READY");
    assertThat(missingCodes(refused)).containsExactly("ORDERS_PENDING", "UNSETTLED");

    collect(visit, "250000");
    assertThat(
            status(
                call(
                    HttpMethod.POST,
                    "/api/v1/medical-orders/" + extra + "/defer",
                    f.doctorToken,
                    Map.of("reason", "Bệnh nhân hẹn làm sau"))))
        .isEqualTo(200);
    assertThat(status(close(f.doctorToken, visit))).isEqualTo(200);
  }

  @Test
  void close_shouldRefuseASecondClose() {
    var f = new Fixture();
    String visit = f.openVisit();
    issueSummary(f, visit);
    collect(visit, "100000");
    assertThat(status(close(f.doctorToken, visit))).isEqualTo(200);

    var again = close(f.doctorToken, visit);

    assertThat(status(again)).isEqualTo(409);
    assertThat(code(again)).isEqualTo("VISIT_CLOSED");
  }

  @Test
  void close_shouldBeRefusedToAnotherDoctorAndToStaff() {
    var f = new Fixture();
    String visit = f.openVisit();
    issueSummary(f, visit);
    collect(visit, "100000");

    assertThat(status(close(f.otherDoctorToken, visit))).isEqualTo(403);
    assertThat(status(close(f.roomStaffToken, visit))).isEqualTo(403);
    assertThat(status(close(null, visit))).isEqualTo(401);
    assertThat(visitStatus(visit)).isEqualTo("IN_PROGRESS");
  }

  /** Once the visit is closed no order can be added, so its fee cannot change any more. */
  @Test
  void addOrder_shouldBeRefused_afterTheVisitIsClosed() {
    var f = new Fixture();
    String visit = f.openVisit();
    issueSummary(f, visit);
    collect(visit, "100000");
    assertThat(status(close(f.doctorToken, visit))).isEqualTo(200);

    var response = addOrder(f.doctorToken, visit, item("Siêu âm", "250000", true));

    assertThat(status(response)).isEqualTo(409);
    assertThat(code(response)).isEqualTo("VISIT_CLOSED");
  }
}

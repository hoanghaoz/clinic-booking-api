package com.se100.clinic.examination;

import static org.assertj.core.api.Assertions.assertThat;

import com.se100.clinic.AbstractIntegrationTest;
import com.se100.clinic.ScheduleTestData;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
 * What a patient can read about their own visits: only results that were released and documents
 * that were issued, and nothing about anybody else's visit.
 */
@TestPropertySource(
    properties = {
      "app.security.jwt.enabled=true",
      "app.security.jwt.secret=test-only-random-key-0123456789-abcdef"
    })
class PatientVisitIntegrationTest extends AbstractIntegrationTest {

  private static final String VISITS = "/api/v1/medical-visits";
  private static final String MINE = VISITS + "/me";

  @Autowired private JdbcTemplate jdbc;

  @Test
  void detail_shouldHideEverything_whileTheDoctorHasNotIssuedIt() {
    var f = new Fixture();
    f.writeDrafts();

    var response = get(MINE + "/" + f.visit, f.patientToken);

    assertThat(status(response)).isEqualTo(200);
    assertThat(maps(data(response).get("orders")))
        .singleElement()
        .satisfies(order -> assertThat(order.get("result")).isNull());
    assertThat(data(response).get("summary")).isNull();
    assertThat(data(response).get("prescription")).isNull();
  }

  @Test
  void detail_shouldShowResultSummaryAndPrescription_onceIssued() {
    var f = new Fixture();
    f.writeDrafts();
    f.issueEverything();

    var response = get(MINE + "/" + f.visit, f.patientToken);

    assertThat(status(response)).isEqualTo(200);
    assertThat(map(data(response).get("visit")))
        .containsEntry("publicId", f.visit)
        .containsEntry("doctorName", "Test doctor")
        .containsEntry("clinicName", "Test clinic")
        .containsEntry("summaryIssued", true);
    var order = maps(data(response).get("orders")).getFirst();
    assertThat(map(order.get("result"))).containsEntry("text", "Không thấy bất thường");
    assertThat(map(data(response).get("summary")))
        .containsEntry("finalDiagnosis", "Viêm họng")
        .containsEntry("conclusion", "Nghỉ ngơi, uống nhiều nước");
    assertThat(maps(map(data(response).get("prescription")).get("items")))
        .singleElement()
        .satisfies(drug -> assertThat(drug).containsEntry("drugName", "Paracetamol 500mg"));
  }

  @Test
  void list_shouldContainOnlyThePatientsOwnVisits() {
    var mine = new Fixture();
    var other = new Fixture();

    var response = get(MINE, mine.patientToken);

    assertThat(status(response)).isEqualTo(200);
    assertThat(maps(response.getBody().get("data")))
        .extracting(visit -> visit.get("publicId"))
        .containsExactly(mine.visit)
        .doesNotContain(other.visit);
  }

  @Test
  void detail_shouldAnswerNotFound_forAnotherPatientsVisit() {
    var mine = new Fixture();
    var other = new Fixture();

    var response = get(MINE + "/" + other.visit, mine.patientToken);

    assertThat(status(response)).isEqualTo(404);
    assertThat(response.getBody()).containsEntry("code", "VISIT_NOT_FOUND");
  }

  @Test
  void list_shouldBeForbidden_forADoctor() {
    var f = new Fixture();

    assertThat(status(get(MINE, f.doctorToken))).isEqualTo(403);
  }

  /** A patient with an account and one visit in progress with their doctor. */
  private final class Fixture {
    final ScheduleTestData data = ScheduleTestData.create(jdbc);
    final String doctorToken = login(data.doctorUsername());
    final String patientToken = login(patientUsername());
    final String visit = openVisit();
    String order;

    private String patientUsername() {
      String username = "patient_" + UUID.randomUUID().toString().substring(0, 8);
      long user = ScheduleTestData.user(jdbc, username, data.password(), "PATIENT");
      jdbc.update("update patients set user_id = ? where id = ?", user, data.patientId());
      return username;
    }

    private String openVisit() {
      long schedule =
          data.schedule(
              data.doctorId(),
              data.roomId(),
              "MORNING",
              data.start(),
              data.start().plusSeconds(14400),
              "OPEN");
      long appointment = data.appointment(schedule, data.start(), 20, "CHECKED_IN");
      long receptionist =
          jdbc.queryForObject(
              "insert into staffs (public_id, user_id, name, status)"
                  + " values (?, ?, 'Desk', 'WORKING') returning id",
              Long.class,
              UUID.randomUUID(),
              ScheduleTestData.user(
                  jdbc, "desk_" + UUID.randomUUID(), data.password(), "MEDICAL_STAFF"));
      return jdbc.queryForObject(
          """
          insert into medical_visits (public_id, code, patient_id, appointment_id,
            received_by_staff_id, received_at, status, primary_doctor_id)
          values (?, ?, ?, ?, ?, ?, 'IN_PROGRESS', ?) returning public_id::text
          """,
          String.class,
          UUID.randomUUID(),
          "PTN_" + UUID.randomUUID().toString().substring(0, 20),
          data.patientId(),
          appointment,
          receptionist,
          Timestamp.from(Instant.now().minus(1, ChronoUnit.HOURS)),
          data.doctorId());
    }

    /** An ordered test with a verified result, a draft summary and a draft prescription. */
    void writeDrafts() {
      String item =
          jdbc.queryForObject(
              """
              insert into medical_items (public_id, name, price, type, active, created_at, updated_at)
              values (?, ?, 100000, 'LAB', true, now(), now()) returning public_id::text
              """,
              String.class,
              UUID.randomUUID(),
              "Công thức máu " + UUID.randomUUID());
      var created =
          call(
              HttpMethod.POST,
              VISITS + "/" + visit + "/orders",
              doctorToken,
              Map.of("itemPublicId", item));
      assertThat(status(created)).isEqualTo(201);
      order = (String) data(created).get("publicId");
      String orderPath = "/api/v1/medical-orders/" + order + "/result";
      ok(HttpMethod.PUT, orderPath, Map.of("resultText", "Không thấy bất thường"));
      ok(HttpMethod.POST, orderPath + "/verify", null);
      ok(
          HttpMethod.PUT,
          VISITS + "/" + visit + "/summary",
          Map.of("finalDiagnosis", "Viêm họng", "conclusion", "Nghỉ ngơi, uống nhiều nước"));
      ok(
          HttpMethod.PUT,
          VISITS + "/" + visit + "/prescription",
          Map.of(
              "items",
              List.of(
                  Map.of(
                      "drugName", "Paracetamol 500mg",
                      "dosage", "1 viên",
                      "timesPerDay", 3,
                      "days", 3,
                      "quantity", 9))));
    }

    void issueEverything() {
      ok(HttpMethod.POST, VISITS + "/" + visit + "/summary/issue", null);
      ok(HttpMethod.POST, VISITS + "/" + visit + "/prescription/issue", null);
    }

    private void ok(HttpMethod method, String path, Object body) {
      assertThat(status(call(method, path, doctorToken, body))).as(path).isEqualTo(200);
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
    return call(HttpMethod.GET, path, token, null);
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

  private static int status(ResponseEntity<?> response) {
    return response.getStatusCode().value();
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

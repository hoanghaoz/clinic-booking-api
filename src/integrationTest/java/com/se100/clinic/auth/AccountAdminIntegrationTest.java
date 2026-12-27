package com.se100.clinic.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.se100.clinic.AbstractAdminIntegrationTest;
import com.se100.clinic.ScheduleTestData;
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

/** An admin creates staff accounts, locks accounts and moves staff between roles. */
class AccountAdminIntegrationTest extends AbstractAdminIntegrationTest {

  private static final String ACCOUNTS = "/api/v1/accounts";
  private static final String PASSWORD = "Password123!";

  @Autowired private JdbcTemplate jdbc;

  @Test
  void create_shouldAddAStaffAccountThatCannotLogInUntilItSetsAPassword() {
    String email = "staff_" + tag() + "@test.invalid";

    var response = call(HttpMethod.POST, ACCOUNTS, Map.of("email", email, "role", "MEDICAL_STAFF"));

    assertThat(response.getStatusCode().value()).isEqualTo(201);
    assertThat(data(response).get("role")).isEqualTo("MEDICAL_STAFF");
    assertThat(data(response).get("username")).isEqualTo(email);
    assertThat(data(response).get("status")).isEqualTo("ACTIVE");
    assertThat(data(response).get("emailVerified")).isEqualTo(false);
    assertThat(data(response).get("userId")).isNotNull();
    assertThat(data(response)).doesNotContainKey("password");
  }

  @Test
  void create_shouldRefuseAPatientOrCompanyRole_andATakenEmail() {
    String email = "staff_" + tag() + "@test.invalid";
    call(HttpMethod.POST, ACCOUNTS, Map.of("email", email, "role", "DOCTOR"));

    for (String role : List.of("PATIENT", "COMPANY")) {
      var response =
          call(HttpMethod.POST, ACCOUNTS, Map.of("email", tag() + "@test.invalid", "role", role));
      assertThat(response.getBody().get("code")).isEqualTo("ACCOUNT_ROLE_NOT_ALLOWED");
    }
    var taken = call(HttpMethod.POST, ACCOUNTS, Map.of("email", email, "role", "ADMIN"));
    assertThat(taken.getBody().get("code")).isEqualTo("EMAIL_EXISTS");
  }

  @Test
  void list_shouldFilterByKeywordRoleAndStatus() {
    String tag = tag();
    account("a_" + tag, "MEDICAL_STAFF");
    account("b_" + tag, "DOCTOR");

    assertThat(usernames(ACCOUNTS + "?keyword=" + tag + "&sort=username"))
        .containsExactly("a_" + tag, "b_" + tag);
    assertThat(usernames(ACCOUNTS + "?keyword=" + tag + "&role=DOCTOR"))
        .containsExactly("b_" + tag);
    assertThat(usernames(ACCOUNTS + "?keyword=" + tag + "&status=DISABLED")).isEmpty();
  }

  @Test
  void disable_shouldCutTheAccountOffAtItsNextRequest_andEnableShouldRestoreLogin() {
    String username = "s_" + tag();
    UUID account = account(username, "MEDICAL_STAFF");
    var session = login(username);
    String token = (String) data(session).get("accessToken");

    var disabled =
        call(HttpMethod.PUT, ACCOUNTS + "/" + account + "/status", Map.of("status", "DISABLED"));

    assertThat(data(disabled).get("status")).isEqualTo("DISABLED");
    assertThat(as(token, "/api/v1/notifications")).isEqualTo(401);
    assertThat(login(username).getStatusCode().value()).isEqualTo(401);
    assertThat(activeSessions(account)).isZero();

    call(HttpMethod.PUT, ACCOUNTS + "/" + account + "/status", Map.of("status", "ACTIVE"));
    assertThat(login(username).getStatusCode().value()).isEqualTo(200);
  }

  @Test
  void changeRole_shouldTakeEffectAtTheNextRequest() {
    String username = "r_" + tag();
    UUID account = account(username, "MEDICAL_STAFF");
    String token = (String) data(login(username)).get("accessToken");
    assertThat(as(token, ACCOUNTS)).isEqualTo(403);

    var changed = call(HttpMethod.PUT, ACCOUNTS + "/" + account + "/role", Map.of("role", "ADMIN"));

    assertThat(data(changed).get("role")).isEqualTo("ADMIN");
    assertThat(as(token, ACCOUNTS)).isEqualTo(200);
    assertThat(activeSessions(account)).isZero();
  }

  @Test
  void changeRole_shouldKeepPatientsAndCompaniesAsTheyAre() {
    UUID patient = account("p_" + tag(), "PATIENT");
    UUID staff = account("m_" + tag(), "MEDICAL_STAFF");

    var fromPatient =
        call(HttpMethod.PUT, ACCOUNTS + "/" + patient + "/role", Map.of("role", "ADMIN"));
    var toCompany =
        call(HttpMethod.PUT, ACCOUNTS + "/" + staff + "/role", Map.of("role", "COMPANY"));

    assertThat(fromPatient.getBody().get("code")).isEqualTo("ACCOUNT_ROLE_NOT_ALLOWED");
    assertThat(toCompany.getBody().get("code")).isEqualTo("ACCOUNT_ROLE_NOT_ALLOWED");
  }

  @Test
  void changeRole_shouldRefuseToStripADoctorWhoHasAProfile() {
    UUID account = account("d_" + tag(), "DOCTOR");
    jdbc.update(
        "insert into doctors (public_id, user_id, code, name, degree, status)"
            + " select ?, id, ?, 'Bác sĩ', 'ThS', 'WORKING' from users where public_id = ?",
        UUID.randomUUID(),
        "BS" + tag(),
        account);

    var response =
        call(HttpMethod.PUT, ACCOUNTS + "/" + account + "/role", Map.of("role", "MEDICAL_STAFF"));

    assertThat(response.getStatusCode().value()).isEqualTo(409);
    assertThat(response.getBody().get("code")).isEqualTo("DOCTOR_ACCOUNT_IN_USE");
    assertThat(role(account)).isEqualTo("DOCTOR");
  }

  @Test
  void admins_shouldNotLockOrDemoteThemselves() {
    String username = "self_" + tag();
    UUID account = account(username, "ADMIN");
    String token = (String) data(login(username)).get("accessToken");
    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth(token);

    for (var change :
        List.of(Map.entry("/status", "status:DISABLED"), Map.entry("/role", "role:DOCTOR"))) {
      String[] pair = change.getValue().split(":");
      var response =
          restTemplate.exchange(
              ACCOUNTS + "/" + account + change.getKey(),
              HttpMethod.PUT,
              new HttpEntity<>(Map.of(pair[0], pair[1]), headers),
              new ParameterizedTypeReference<Map<String, Object>>() {});
      assertThat(response.getBody().get("code")).isEqualTo("OWN_ACCOUNT_PROTECTED");
    }
    assertThat(role(account)).isEqualTo("ADMIN");
  }

  @Test
  void accounts_shouldBeForAdminsOnly() {
    String username = "n_" + tag();
    account(username, "MEDICAL_STAFF");
    String token = (String) data(login(username)).get("accessToken");

    assertThat(as(token, ACCOUNTS)).isEqualTo(403);
    var missing = call(HttpMethod.GET, ACCOUNTS + "/" + UUID.randomUUID(), null);
    assertThat(missing.getBody().get("code")).isEqualTo("ACCOUNT_NOT_FOUND");
  }

  private static String tag() {
    return UUID.randomUUID().toString().substring(0, 8);
  }

  private UUID account(String username, String role) {
    long id = ScheduleTestData.user(jdbc, username, PASSWORD, role);
    return jdbc.queryForObject("select public_id from users where id = ?", UUID.class, id);
  }

  private String role(UUID account) {
    return jdbc.queryForObject("select role from users where public_id = ?", String.class, account);
  }

  private int activeSessions(UUID account) {
    return jdbc.queryForObject(
        "select count(*) from refresh_tokens t join users u on u.id = t.user_id"
            + " where u.public_id = ? and t.revoked_at is null",
        Integer.class,
        account);
  }

  private ResponseEntity<Map<String, Object>> login(String username) {
    return call(
        HttpMethod.POST, "/api/v1/auth/login", Map.of("username", username, "password", PASSWORD));
  }

  private ResponseEntity<Map<String, Object>> call(HttpMethod method, String path, Object body) {
    return restTemplate.exchange(
        path, method, new HttpEntity<>(body), new ParameterizedTypeReference<>() {});
  }

  private int as(String token, String path) {
    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth(token);
    return restTemplate
        .exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class)
        .getStatusCode()
        .value();
  }

  private List<String> usernames(String path) {
    return ((List<?>) call(HttpMethod.GET, path, null).getBody().get("data"))
        .stream().map(row -> (String) ((Map<?, ?>) row).get("username")).toList();
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> data(ResponseEntity<Map<String, Object>> response) {
    return (Map<String, Object>) response.getBody().get("data");
  }
}

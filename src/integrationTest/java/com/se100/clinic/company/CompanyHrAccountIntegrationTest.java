package com.se100.clinic.company;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import com.se100.clinic.AbstractAdminIntegrationTest;
import com.se100.clinic.ScheduleTestData;
import com.se100.clinic.shared.mail.Mail;
import com.se100.clinic.shared.mail.MailService;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** After signing a contract, an admin opens the company's HR account and prints the handover. */
class CompanyHrAccountIntegrationTest extends AbstractAdminIntegrationTest {

  @Autowired private JdbcTemplate jdbc;
  @MockitoBean private MailService mailService;

  private record Deal(UUID company, UUID contract, String companyName, String contractCode) {
    String path() {
      return "/api/v1/companies/" + company + "/contracts/" + contract;
    }
  }

  @Test
  void hrAccount_shouldBeOpenedLinkedAndInvitedWithoutAPassword() {
    Deal deal = deal("ACTIVE");
    String email = "hr_" + tag() + "@test.invalid";

    var response = post(deal.path() + "/hr-account", Map.of("email", email));

    assertThat(response.getStatusCode().value()).isEqualTo(200);
    assertThat(data(response).get("created")).isEqualTo(true);
    assertThat(data(response).get("username")).isEqualTo(email);
    assertThat(jdbc.queryForObject("select role from users where email = ?", String.class, email))
        .isEqualTo("COMPANY");
    var listed = get("/api/v1/companies/" + deal.company() + "/representatives");
    assertThat((List<?>) listed.getBody().get("data"))
        .singleElement()
        .satisfies(
            row -> {
              Map<?, ?> hr = (Map<?, ?>) row;
              assertThat(hr.get("email")).isEqualTo(email);
              assertThat(hr.get("active")).isEqualTo(true);
              assertThat(hr.get("emailVerified")).isEqualTo(false);
            });
    verify(mailService, timeout(5000))
        .send(
            argThat(
                (Mail mail) ->
                    mail.to().equals(email)
                        && mail.code() == null
                        && mail.body().contains("Quên mật khẩu")
                        && mail.body().contains("/forgot-password")));
  }

  @Test
  void hrAccount_shouldReuseTheSameHrAccountForALaterContract() {
    Deal deal = deal("ACTIVE");
    String email = "hr_" + tag() + "@test.invalid";
    var first = post(deal.path() + "/hr-account", Map.of("email", email));

    var again = post(deal.path() + "/hr-account", Map.of("email", email.toUpperCase()));

    assertThat(data(again).get("created")).isEqualTo(false);
    assertThat(data(again).get("userId")).isEqualTo(data(first).get("userId"));
  }

  @Test
  void hrAccount_shouldRetireThePasswordOfAnUnverifiedSelfRegistration() {
    String username = "squat_" + tag();
    long user = ScheduleTestData.user(jdbc, username, "Password123!", "COMPANY");
    jdbc.update("update users set email_verified_at = null where id = ?", user);
    String before = passwordOf(user);

    post(deal("ACTIVE").path() + "/hr-account", Map.of("email", username + "@test.invalid"));

    assertThat(passwordOf(user)).isNotEqualTo(before);
  }

  @Test
  void hrAccount_shouldNeedAnActiveContract_andAnEmailThatIsNotSomeoneElses() {
    var draft = post(deal("DRAFT").path() + "/hr-account", Map.of("email", tag() + "@t.invalid"));
    assertThat(draft.getStatusCode().value()).isEqualTo(409);

    String staff = "st_" + tag();
    ScheduleTestData.user(jdbc, staff, "Password123!", "MEDICAL_STAFF");
    var taken =
        post(deal("ACTIVE").path() + "/hr-account", Map.of("email", staff + "@test.invalid"));
    assertThat(taken.getBody().get("code")).isEqualTo("EMAIL_EXISTS");
  }

  @Test
  void handover_shouldPrintHowToSignInButNoPassword() throws Exception {
    Deal deal = deal("ACTIVE");
    String email = "hr_" + tag() + "@test.invalid";
    var account = data(post(deal.path() + "/hr-account", Map.of("email", email)));

    var pdf =
        restTemplate.exchange(
            deal.path() + "/handover?userId=" + account.get("userId"),
            HttpMethod.GET,
            null,
            byte[].class);

    assertThat(pdf.getStatusCode().value()).isEqualTo(200);
    assertThat(pdf.getHeaders().getContentType().toString()).isEqualTo("application/pdf");
    try (var document = Loader.loadPDF(pdf.getBody())) {
      String text = new PDFTextStripper().getText(document);
      assertThat(text)
          .contains("BIÊN BẢN BÀN GIAO TÀI KHOẢN")
          .contains(deal.companyName(), deal.contractCode(), email)
          .contains("Quên mật khẩu", "không ghi mật khẩu");
    }
    var stranger = get(deal.path() + "/handover?userId=999999999");
    assertThat(stranger.getBody().get("code")).isEqualTo("COMPANY_HR_ACCOUNT_NOT_FOUND");
  }

  @Test
  void hrAccount_shouldBeForAdminsOnly() {
    String username = "hr_" + tag();
    ScheduleTestData.user(jdbc, username, "Password123!", "COMPANY");
    var session =
        post("/api/v1/auth/login", Map.of("username", username, "password", "Password123!"));
    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth((String) data(session).get("accessToken"));

    var response =
        restTemplate.exchange(
            deal("ACTIVE").path() + "/hr-account",
            HttpMethod.POST,
            new HttpEntity<>(Map.of("email", tag() + "@test.invalid"), headers),
            String.class);

    assertThat(response.getStatusCode().value()).isEqualTo(403);
  }

  private Deal deal(String status) {
    String tag = tag();
    UUID company = UUID.randomUUID();
    UUID contract = UUID.randomUUID();
    long companyId =
        jdbc.queryForObject(
            """
            insert into companies (public_id, code, name, tax_code, address, status)
            values (?, ?, ?, ?, 'Địa chỉ công ty', 'ACTIVE') returning id
            """,
            Long.class,
            company,
            "HR_" + tag,
            "Công ty " + tag,
            "TAX_" + tag);
    jdbc.update(
        """
        insert into corporate_contracts
          (public_id, company_id, code, starts_on, ends_on, booking_priority, status, version,
           created_by_user_id)
        values (?, ?, ?, ?, ?, 0, ?, 0, ?)
        """,
        contract,
        companyId,
        "HD-" + tag,
        LocalDate.now().minusDays(1),
        LocalDate.now().plusMonths(3),
        status,
        ScheduleTestData.user(jdbc, "by_" + tag, "Password123!", "ADMIN"));
    return new Deal(company, contract, "Công ty " + tag, "HD-" + tag);
  }

  private static String tag() {
    return UUID.randomUUID().toString().substring(0, 8);
  }

  private String passwordOf(long user) {
    return jdbc.queryForObject(
        "select password_hashed from users where id = ?", String.class, user);
  }

  private ResponseEntity<Map<String, Object>> get(String path) {
    return restTemplate.exchange(path, HttpMethod.GET, null, new ParameterizedTypeReference<>() {});
  }

  private ResponseEntity<Map<String, Object>> post(String path, Object body) {
    return restTemplate.exchange(
        path, HttpMethod.POST, new HttpEntity<>(body), new ParameterizedTypeReference<>() {});
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> data(ResponseEntity<Map<String, Object>> response) {
    return (Map<String, Object>) response.getBody().get("data");
  }
}

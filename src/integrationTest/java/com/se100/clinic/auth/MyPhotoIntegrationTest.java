package com.se100.clinic.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.se100.clinic.AbstractAdminIntegrationTest;
import com.se100.clinic.ScheduleTestData;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.util.LinkedMultiValueMap;

/** Each account replaces its own photo; a doctor's account photo is the one on the public card. */
class MyPhotoIntegrationTest extends AbstractAdminIntegrationTest {

  private static final String MINE = "/api/v1/auth/me/photo";
  private static final String PASSWORD = "Password123!";
  private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x01};

  @MockitoBean private AvatarStorage storage;
  @Autowired private JdbcTemplate jdbc;

  @Test
  void adminDoctorAndPatient_shouldEachReplaceTheirOwnPhoto() {
    when(storage.upload(any(), any()))
        .thenReturn("https://img/admin", "https://img/doctor", "https://img/patient");
    String doctorName = "d_" + tag();
    String patientName = "p_" + tag();
    long doctorUser = ScheduleTestData.user(jdbc, doctorName, PASSWORD, "DOCTOR");
    ScheduleTestData.user(jdbc, patientName, PASSWORD, "PATIENT");
    Long doctorId =
        jdbc.queryForObject(
            "insert into doctors (public_id, user_id, code, name, degree, status)"
                + " values (?, ?, ?, 'Bác sĩ', 'ThS', 'WORKING') returning id",
            Long.class,
            UUID.randomUUID(),
            doctorUser,
            "BS" + tag());

    assertThat(photo(put(MINE, null))).isEqualTo("https://img/admin");
    String doctorToken = token(doctorName);
    assertThat(photo(put(MINE, doctorToken))).isEqualTo("https://img/doctor");
    String patientToken = token(patientName);
    assertThat(photo(put(MINE, patientToken))).isEqualTo("https://img/patient");

    assertThat(photo(get(MINE, null))).isEqualTo("https://img/admin");
    assertThat(photo(get(MINE, patientToken))).isEqualTo("https://img/patient");
    assertThat(photo(get("/api/v1/doctors/" + doctorId, null))).isEqualTo("https://img/doctor");
  }

  @Test
  void admin_shouldUploadOnBehalfOfADoctor() {
    when(storage.upload(any(), any())).thenReturn("https://img/by-admin");
    String doctorName = "d_" + tag();
    long doctorUser = ScheduleTestData.user(jdbc, doctorName, PASSWORD, "DOCTOR");
    Long doctorId =
        jdbc.queryForObject(
            "insert into doctors (public_id, user_id, code, name, degree, status)"
                + " values (?, ?, ?, 'Bác sĩ', 'ThS', 'WORKING') returning id",
            Long.class,
            UUID.randomUUID(),
            doctorUser,
            "BS" + tag());

    assertThat(photo(put("/api/v1/doctors/" + doctorId + "/photo", null)))
        .isEqualTo("https://img/by-admin");
    assertThat(photo(get(MINE, token(doctorName)))).isEqualTo("https://img/by-admin");
  }

  private static String tag() {
    return UUID.randomUUID().toString().substring(0, 8);
  }

  private static HttpHeaders bearer(String token) {
    HttpHeaders headers = new HttpHeaders();
    if (token != null) {
      headers.setBearerAuth(token);
    }
    return headers;
  }

  private ResponseEntity<Map<String, Object>> get(String path, String token) {
    return exchange(path, HttpMethod.GET, new HttpEntity<>(bearer(token)));
  }

  /** Multipart upload; a null token means the seeded admin. */
  private ResponseEntity<Map<String, Object>> put(String path, String token) {
    var body = new LinkedMultiValueMap<String, Object>();
    body.add(
        "file",
        new ByteArrayResource(JPEG) {
          @Override
          public String getFilename() {
            return "a.jpg";
          }
        });
    HttpHeaders headers = bearer(token);
    headers.setContentType(MediaType.MULTIPART_FORM_DATA);
    return exchange(path, HttpMethod.PUT, new HttpEntity<>(body, headers));
  }

  private String token(String username) {
    var response =
        exchange(
            "/api/v1/auth/login",
            HttpMethod.POST,
            new HttpEntity<>(Map.of("username", username, "password", PASSWORD)));
    return (String) ((Map<?, ?>) response.getBody().get("data")).get("accessToken");
  }

  private ResponseEntity<Map<String, Object>> exchange(
      String path, HttpMethod method, HttpEntity<?> entity) {
    return restTemplate.exchange(path, method, entity, new ParameterizedTypeReference<>() {});
  }

  private static Object photo(ResponseEntity<Map<String, Object>> response) {
    assertThat(response.getStatusCode().value()).isEqualTo(200);
    return ((Map<?, ?>) response.getBody().get("data")).get("photoUrl");
  }
}

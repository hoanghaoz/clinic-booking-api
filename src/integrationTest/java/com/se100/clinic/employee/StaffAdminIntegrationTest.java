package com.se100.clinic.employee;

import static org.assertj.core.api.Assertions.assertThat;

import com.se100.clinic.AbstractAdminIntegrationTest;
import com.se100.clinic.ScheduleTestData;
import java.util.ArrayList;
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

/** An admin gives a medical staff account a profile and assigns it to clinics. */
class StaffAdminIntegrationTest extends AbstractAdminIntegrationTest {

  private static final String STAFFS = "/api/v1/staffs";

  @Autowired private JdbcTemplate jdbc;
  @Autowired private StaffService staffService;

  private record Clinic(long id, UUID publicId) {}

  @Test
  void create_shouldMakeTheAccountWorkAtItsClinics() {
    long user = account("MEDICAL_STAFF");
    Clinic clinic = clinic();

    var response = create(user, "Lễ tân Một", List.of(clinic.publicId()));

    assertThat(response.getStatusCode().value()).isEqualTo(201);
    assertThat(data(response).get("status")).isEqualTo("WORKING");
    assertThat(clinicIds(data(response))).containsExactly(clinic.publicId());
    assertThat(((Map<?, ?>) data(response).get("account")).get("userId")).isEqualTo((int) user);
    assertThat(staffService.findWorkingStaffIdAssignedToClinic(publicIdOf(user), clinic.id()))
        .isPresent();
  }

  @Test
  void create_shouldRefuseAnAccountThatIsNotFreeMedicalStaff() {
    long doctor = account("DOCTOR");
    long taken = account("MEDICAL_STAFF");
    Clinic clinic = clinic();
    create(taken, "Đã có hồ sơ", List.of(clinic.publicId()));

    assertThat(code(create(doctor, "Bác sĩ", List.of(clinic.publicId()))))
        .isEqualTo("ACCOUNT_NOT_MEDICAL_STAFF");
    assertThat(code(create(taken, "Lần hai", List.of(clinic.publicId()))))
        .isEqualTo("STAFF_ALREADY_EXISTS");
    assertThat(code(create(999_999_999L, "Không có", List.of(clinic.publicId()))))
        .isEqualTo("STAFF_ACCOUNT_NOT_FOUND");
  }

  @Test
  void create_shouldSaveNothing_whenAClinicDoesNotExist() {
    long user = account("MEDICAL_STAFF");

    var response = create(user, "Sai cơ sở", List.of(clinic().publicId(), UUID.randomUUID()));

    assertThat(code(response)).isEqualTo("STAFF_CLINIC_NOT_FOUND");
    assertThat(
            jdbc.queryForObject(
                "select count(*) from staffs where user_id = ?", Integer.class, user))
        .isZero();
  }

  @Test
  void update_shouldReplaceTheClinics_andStoppingWorkShouldRemoveDeskAccess() {
    long user = account("MEDICAL_STAFF");
    Clinic first = clinic();
    Clinic second = clinic();
    Clinic third = clinic();
    var created = create(user, "Lễ tân", List.of(first.publicId(), second.publicId()));
    String path = STAFFS + "/" + data(created).get("publicId");

    var moved =
        call(
            HttpMethod.PUT,
            path,
            body("Tên mới", "WORKING", List.of(second.publicId(), third.publicId())));

    assertThat(data(moved).get("name")).isEqualTo("Tên mới");
    assertThat(clinicIds(data(moved)))
        .containsExactlyInAnyOrder(second.publicId(), third.publicId());
    assertThat(staffService.findWorkingStaffIdAssignedToClinic(publicIdOf(user), first.id()))
        .isEmpty();
    assertThat(staffService.findWorkingStaffIdAssignedToClinic(publicIdOf(user), third.id()))
        .isPresent();

    call(HttpMethod.PUT, path, body("Tên mới", "NOT_WORKING", List.of(third.publicId())));
    assertThat(staffService.findWorkingStaffIdAssignedToClinic(publicIdOf(user), third.id()))
        .isEmpty();
  }

  @Test
  void list_shouldFilterByNameStatusAndClinic_andAvailableAccountsShouldSkipLinkedOnes() {
    String tag = UUID.randomUUID().toString().substring(0, 8);
    Clinic here = clinic();
    Clinic there = clinic();
    long linked = account("MEDICAL_STAFF");
    long other = account("MEDICAL_STAFF");
    long free = account("MEDICAL_STAFF");
    create(linked, "An " + tag, List.of(here.publicId()));
    create(other, "Bình " + tag, List.of(there.publicId()));

    assertThat(names(STAFFS + "?keyword=" + tag + "&sort=name"))
        .containsExactly("An " + tag, "Bình " + tag);
    assertThat(names(STAFFS + "?keyword=" + tag + "&clinicPublicId=" + here.publicId()))
        .containsExactly("An " + tag);
    assertThat(names(STAFFS + "?keyword=" + tag + "&status=NOT_WORKING")).isEmpty();

    var available =
        (List<?>)
            call(HttpMethod.GET, STAFFS + "/available-accounts?keyword=" + username(free), null)
                .getBody()
                .get("data");
    assertThat(available).hasSize(1);
    var taken =
        (List<?>)
            call(HttpMethod.GET, STAFFS + "/available-accounts?keyword=" + username(linked), null)
                .getBody()
                .get("data");
    assertThat(taken).isEmpty();
  }

  @Test
  void staffs_shouldBeForAdminsOnly() {
    String username = username(account("MEDICAL_STAFF"));
    var session =
        call(
            HttpMethod.POST,
            "/api/v1/auth/login",
            Map.of("username", username, "password", "Password123!"));
    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth((String) data(session).get("accessToken"));

    var response =
        restTemplate.exchange(STAFFS, HttpMethod.GET, new HttpEntity<>(headers), String.class);

    assertThat(response.getStatusCode().value()).isEqualTo(403);
  }

  private ResponseEntity<Map<String, Object>> create(long userId, String name, List<UUID> clinics) {
    return call(
        HttpMethod.POST,
        STAFFS,
        Map.of("userId", userId, "name", name, "clinicPublicIds", clinics));
  }

  private static Map<String, Object> body(String name, String status, List<UUID> clinics) {
    return Map.of("name", name, "status", status, "clinicPublicIds", clinics);
  }

  private ResponseEntity<Map<String, Object>> call(HttpMethod method, String path, Object body) {
    return restTemplate.exchange(
        path, method, new HttpEntity<>(body), new ParameterizedTypeReference<>() {});
  }

  private long account(String role) {
    String username = "st_" + UUID.randomUUID().toString().substring(0, 8);
    return ScheduleTestData.user(jdbc, username, "Password123!", role);
  }

  private String username(long user) {
    return jdbc.queryForObject("select username from users where id = ?", String.class, user);
  }

  private UUID publicIdOf(long user) {
    return jdbc.queryForObject("select public_id from users where id = ?", UUID.class, user);
  }

  private Clinic clinic() {
    UUID publicId = UUID.randomUUID();
    long id =
        jdbc.queryForObject(
            """
            insert into clinics (public_id, code, name, address, phone_number, status)
            values (?, ?, 'Cơ sở thử', 'Địa chỉ', '0900000002', 'OPENING') returning id
            """,
            Long.class,
            publicId,
            "ST_" + publicId.toString().substring(0, 12));
    return new Clinic(id, publicId);
  }

  private static List<UUID> clinicIds(Map<String, Object> staff) {
    List<UUID> ids = new ArrayList<>();
    for (Object clinic : (List<?>) staff.get("clinics")) {
      ids.add(UUID.fromString((String) ((Map<?, ?>) clinic).get("publicId")));
    }
    return ids;
  }

  private List<String> names(String path) {
    return ((List<?>) call(HttpMethod.GET, path, null).getBody().get("data"))
        .stream().map(row -> (String) ((Map<?, ?>) row).get("name")).toList();
  }

  private static String code(ResponseEntity<Map<String, Object>> response) {
    return (String) response.getBody().get("code");
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> data(ResponseEntity<Map<String, Object>> response) {
    return (Map<String, Object>) response.getBody().get("data");
  }
}

package com.se100.clinic.appointment;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.se100.clinic.appointment.BookingDtos.Ticket;
import com.se100.clinic.appointment.WaitlistDtos.WaitlistItem;
import com.se100.clinic.appointment.enums.AppointmentStatus;
import com.se100.clinic.appointment.enums.WaitlistStatus;
import com.se100.clinic.auth.AuthDtos.AccountIdentity;
import com.se100.clinic.auth.AuthenticatedUserService;
import com.se100.clinic.shared.error.ConflictException;
import com.se100.clinic.shared.error.GlobalExceptionHandler;
import com.se100.clinic.shared.error.NotFoundException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.MethodParameter;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

@ExtendWith(MockitoExtension.class)
class WaitlistControllerTest {

  private static final String BASE = "/api/v1/waitlists";
  private static final Long USER_ID = 42L;
  private static final UUID PUBLIC_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
  private static final UUID SCHEDULE_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
  private static final UUID SERVICE_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");

  @Mock private WaitlistService waitlistService;
  @Mock private AuthenticatedUserService users;

  private MockMvc mockMvc;
  private Jwt activeJwt;

  @BeforeEach
  void setUp() {
    activeJwt = Jwt.withTokenValue("tok").header("alg", "HS256").subject("user-subject").build();
    lenient()
        .when(users.identityForSubject("user-subject"))
        .thenReturn(Optional.of(new AccountIdentity(USER_ID, "patient1", "PATIENT")));
    mockMvc =
        MockMvcBuilders.standaloneSetup(new WaitlistController(waitlistService, users))
            .setControllerAdvice(new GlobalExceptionHandler())
            .setCustomArgumentResolvers(
                new HandlerMethodArgumentResolver() {
                  @Override
                  public boolean supportsParameter(MethodParameter parameter) {
                    return Jwt.class.isAssignableFrom(parameter.getParameterType());
                  }

                  @Override
                  public Object resolveArgument(
                      MethodParameter parameter,
                      ModelAndViewContainer mavContainer,
                      NativeWebRequest webRequest,
                      WebDataBinderFactory binderFactory) {
                    return activeJwt;
                  }
                })
            .build();
  }

  @Test
  void register_shouldReturn201WithLocationAndData() throws Exception {
    when(waitlistService.register(eq(USER_ID), any())).thenReturn(sampleItem());

    mockMvc
        .perform(
            post(BASE)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "schedulePublicId": "22222222-2222-2222-2222-222222222222",
                      "clinicId": 1,
                      "doctorId": 2,
                      "servicePublicId": "33333333-3333-3333-3333-333333333333"
                    }
                    """))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", BASE + "/me/" + PUBLIC_ID))
        .andExpect(jsonPath("$.data.publicId").value(PUBLIC_ID.toString()))
        .andExpect(jsonPath("$.data.status").value("WAITING"))
        .andExpect(jsonPath("$.data.queuePosition").value(1));
  }

  @Test
  void listMine_shouldReturnDataAndMeta_andRejectInvalidSort() throws Exception {
    when(waitlistService.listMine(eq(USER_ID), eq(WaitlistStatus.WAITING), any()))
        .thenReturn(new PageImpl<>(List.of(sampleItem()), PageRequest.of(0, 20), 1));

    mockMvc
        .perform(get(BASE + "/me?status=WAITING"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data[0].publicId").value(PUBLIC_ID.toString()))
        .andExpect(jsonPath("$.meta.page").value(1))
        .andExpect(jsonPath("$.meta.totalElements").value(1));

    mockMvc
        .perform(get(BASE + "/me?sort=password"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
  }

  @Test
  void confirm_shouldReturnTicketOr409WhenExpired() throws Exception {
    Ticket ticket =
        new Ticket(
            UUID.randomUUID(),
            "AP-CONFIRMED",
            "base64qr",
            AppointmentStatus.CONFIRMED,
            Instant.parse("2026-12-20T01:00:00Z"),
            Instant.parse("2026-12-20T01:20:00Z"),
            1L,
            "Cơ sở Q1",
            2L,
            "BS. An",
            new BigDecimal("200000"),
            BigDecimal.ZERO,
            null,
            null);
    when(waitlistService.confirmOffer(USER_ID, PUBLIC_ID)).thenReturn(ticket);

    mockMvc
        .perform(post(BASE + "/me/" + PUBLIC_ID + "/confirm"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.code").value("AP-CONFIRMED"))
        .andExpect(jsonPath("$.data.status").value("CONFIRMED"));

    when(waitlistService.confirmOffer(USER_ID, PUBLIC_ID))
        .thenThrow(
            new ConflictException(
                WaitlistErrorCode.WAITLIST_OFFER_EXPIRED, "Hạn xác nhận giữ chỗ đã hết"));

    mockMvc
        .perform(post(BASE + "/me/" + PUBLIC_ID + "/confirm"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("WAITLIST_OFFER_EXPIRED"));
  }

  @Test
  void cancel_shouldReturn204AndEmptyBody() throws Exception {
    mockMvc.perform(delete(BASE + "/me/" + PUBLIC_ID)).andExpect(status().isNoContent());
    verify(waitlistService).cancel(USER_ID, PUBLIC_ID);
  }

  @Test
  void getMine_shouldReturn404And401() throws Exception {
    when(waitlistService.getMine(USER_ID, PUBLIC_ID))
        .thenThrow(new NotFoundException(WaitlistErrorCode.WAITLIST_NOT_FOUND, "Không tìm thấy"));

    mockMvc
        .perform(get(BASE + "/me/" + PUBLIC_ID))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("WAITLIST_NOT_FOUND"));

    activeJwt = null;
    mockMvc
        .perform(get(BASE + "/me"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
  }

  private static WaitlistItem sampleItem() {
    return new WaitlistItem(
        PUBLIC_ID,
        SCHEDULE_ID,
        1L,
        "Cơ sở Q1",
        2L,
        "BS. An",
        3L,
        "Nội",
        "MORNING",
        LocalDate.of(2026, 12, 20),
        Instant.parse("2026-12-20T01:00:00Z"),
        Instant.parse("2026-12-20T05:00:00Z"),
        20,
        null,
        null,
        null,
        SERVICE_ID,
        "Khám tổng quát",
        0,
        WaitlistStatus.WAITING,
        1,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        Instant.parse("2026-12-10T01:00:00Z"));
  }
}

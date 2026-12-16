package com.se100.clinic.appointment;

import com.se100.clinic.auth.AuthenticatedUserService;
import com.se100.clinic.shared.api.ApiResult;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.CommonErrorCode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
class AppointmentOperationsController {
  private final AuthenticatedUserService users;
  private final AppointmentOperations operations;

  record MakeupRequest(@NotNull UUID schedulePublicId, @NotNull Instant startAt) {}

  record LeaveRequest(@NotBlank @Size(max = 500) String reason) {}

  @GetMapping("/appointments/manage/{id}/deferred-orders")
  @PreAuthorize("hasRole('MEDICAL_STAFF')")
  ApiResult<List<AppointmentOperations.DeferredOrder>> deferred(
      @AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
    return ApiResult.of(operations.deferred(user(jwt), id));
  }

  @PostMapping("/appointments/manage/makeup/{order}")
  @PreAuthorize("hasRole('MEDICAL_STAFF')")
  ApiResult<BookingDtos.Ticket> makeup(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID order,
      @Valid @RequestBody MakeupRequest request) {
    return ApiResult.of(
        operations.makeup(user(jwt), order, request.schedulePublicId(), request.startAt()));
  }

  @GetMapping("/doctor-schedules/unexpected-leave")
  @PreAuthorize("hasAnyRole('ADMIN', 'MEDICAL_STAFF')")
  ApiResult<List<AppointmentOperations.LeaveSchedule>> leaveSchedules(
      @AuthenticationPrincipal Jwt jwt,
      Authentication auth,
      @RequestParam @Positive Long clinicId,
      @RequestParam LocalDate date) {
    return ApiResult.of(operations.leaveSchedules(user(jwt), admin(auth), clinicId, date));
  }

  @GetMapping("/doctor-schedules/{id}/unexpected-leave")
  @PreAuthorize("hasAnyRole('ADMIN', 'MEDICAL_STAFF')")
  ApiResult<AppointmentOperations.Leave> leave(
      @AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID id) {
    return ApiResult.of(operations.leave(user(jwt), admin(auth), id));
  }

  @PostMapping("/doctor-schedules/{id}/unexpected-leave")
  @PreAuthorize("hasAnyRole('ADMIN', 'MEDICAL_STAFF')")
  ApiResult<AppointmentOperations.Leave> markLeave(
      @AuthenticationPrincipal Jwt jwt,
      Authentication auth,
      @PathVariable UUID id,
      @Valid @RequestBody LeaveRequest request) {
    return ApiResult.of(operations.markLeave(user(jwt), admin(auth), id, request.reason()));
  }

  private Long user(Jwt jwt) {
    return users
        .identityForSubject(jwt.getSubject())
        .orElseThrow(() -> new BusinessException(CommonErrorCode.AUTH_REQUIRED, "Cần đăng nhập"))
        .userId();
  }

  private static boolean admin(Authentication auth) {
    return auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
  }
}

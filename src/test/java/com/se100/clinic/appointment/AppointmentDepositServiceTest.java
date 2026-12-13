package com.se100.clinic.appointment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.se100.clinic.appointment.AppointmentDepositService.CounterAppointment;
import com.se100.clinic.appointment.enums.AppointmentStatus;
import com.se100.clinic.schedule.ScheduleDtos.ScheduleResponse;
import com.se100.clinic.schedule.ScheduleService;
import com.se100.clinic.shared.error.NotFoundException;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AppointmentDepositServiceTest {

  @Mock private AppointmentRepository appointments;
  @Mock private ScheduleService scheduleService;
  @InjectMocks private AppointmentDepositService service;

  @Test
  void findForCounter_shouldMatchCodeIgnoringCaseAndSpaces() {
    Appointment appointment = new Appointment();
    appointment.setId(7L);
    appointment.setScheduleId(3L);
    appointment.setStatus(AppointmentStatus.CHECKED_IN);
    when(appointments.findByCode("AP-ABC123")).thenReturn(Optional.of(appointment));
    when(scheduleService.getById(3L)).thenReturn(scheduleAt(9L));

    CounterAppointment found = service.findForCounter("  ap-abc123 ");

    assertThat(found).isEqualTo(new CounterAppointment(7L, 9L, AppointmentStatus.CHECKED_IN));
  }

  @Test
  void findForCounter_shouldThrowNotFound_whenCodeUnknown() {
    when(appointments.findByCode("AP-NONE")).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.findForCounter("ap-none"))
        .isInstanceOf(NotFoundException.class);
  }

  @Test
  void findForCounter_shouldThrowNotFound_whenCodeMissing() {
    assertThatThrownBy(() -> service.findForCounter(null)).isInstanceOf(NotFoundException.class);
  }

  private static ScheduleResponse scheduleAt(Long clinicId) {
    return new ScheduleResponse(
        null, null, null, clinicId, null, null, null, null, null, null, null, null, null);
  }
}

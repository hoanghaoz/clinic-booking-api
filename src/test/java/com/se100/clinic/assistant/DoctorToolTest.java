package com.se100.clinic.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.se100.clinic.doctor.DoctorDtos;
import com.se100.clinic.doctor.DoctorService;
import com.se100.clinic.employee.enums.EmployeeStatus;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

public class DoctorToolTest {
  private final DoctorService doctorService = mock(DoctorService.class);
  private final DoctorTool tool = new DoctorTool(doctorService);

  @Test
  void getDoctors_shouldReturnSpecialitiesName() {
    // arrange
    var found =
        new DoctorDtos.DoctorResponse(
            7L,
            99L,
            "BS01",
            "Lan",
            "ThS",
            EmployeeStatus.WORKING,
            List.of(new DoctorDtos.DoctorSpecialtyResponse(5L, "TM", "Tim mạch", true)),
            Instant.EPOCH,
            null);
    when(doctorService.list(eq("Lan"), isNull(), eq(EmployeeStatus.WORKING), any()))
        .thenReturn(new PageImpl<>(List.of(found)));

    // act
    var result = tool.getDoctors("Lan", null);

    // assert
    assertThat(result.items())
        .containsExactly(new DoctorTool.DoctorCard(7L, "Lan", "ThS", List.of("Tim mạch")));
  }

  @Test
  void getDoctors_shouldSayWhenTheListIsCut() {
    var found =
        new DoctorDtos.DoctorResponse(
            7L,
            99L,
            "BS01",
            "Lan",
            "ThS",
            EmployeeStatus.WORKING,
            List.of(new DoctorDtos.DoctorSpecialtyResponse(5L, "TM", "Tim mạch", true)),
            Instant.EPOCH,
            null);

    when(doctorService.list(any(), any(), any(), any()))
        .thenReturn(new PageImpl<>(List.of(found), PageRequest.of(0, 1), 2));

    assertThat(tool.getDoctors("Lan", null).truncated()).isTrue();
  }

  @Test
  void getDoctors_shouldReturnEmptySpecialitiesIfItUnActive() {
    // arrange
    var found =
        new DoctorDtos.DoctorResponse(
            7L,
            99L,
            "BS01",
            "Lan",
            "ThS",
            EmployeeStatus.WORKING,
            List.of(new DoctorDtos.DoctorSpecialtyResponse(5L, "TM", "Tim mạch", false)),
            Instant.EPOCH,
            null);
    when(doctorService.list(eq("Lan"), isNull(), eq(EmployeeStatus.WORKING), any()))
        .thenReturn(new PageImpl<>(List.of(found)));

    when(doctorService.list(eq("Lan"), isNull(), eq(EmployeeStatus.WORKING), any()))
        .thenReturn(new PageImpl<>(List.of(found)));

    assertThat(tool.getDoctors("Lan", null).items().getFirst().specialtyNames().isEmpty()).isTrue();
  }
}

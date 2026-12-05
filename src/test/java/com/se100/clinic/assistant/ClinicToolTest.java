package com.se100.clinic.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.se100.clinic.doctor.SpecialtyDtos.SpecialtyResponse;
import com.se100.clinic.doctor.SpecialtyService;
import com.se100.clinic.facility.FacilitySchedulingService;
import com.se100.clinic.facility.FacilitySchedulingService.BookingClinic;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

class ClinicToolTest {
  private final FacilitySchedulingService facilities = mock(FacilitySchedulingService.class);
  private final SpecialtyService specialties = mock(SpecialtyService.class);
  private final ClinicTool tool = new ClinicTool(facilities, specialties);

  @Test
  void listClinics_shouldReturnWhatTheModelNeeds() {
    var clinic = new BookingClinic(3L, UUID.randomUUID(), "Cơ sở 1", "Quận 1");
    when(facilities.openClinics(any())).thenReturn(new PageImpl<>(List.of(clinic)));

    var result = tool.listClinics();

    assertThat(result.items()).containsExactly(clinic);
    assertThat(result.truncated()).isFalse();
  }

  @Test
  void listClinics_shouldSayWhenTheListIsCut() {
    var one = new BookingClinic(3L, UUID.randomUUID(), "Cơ sở 1", "Quận 1");
    when(facilities.openClinics(any()))
        .thenReturn(new PageImpl<>(List.of(one), PageRequest.of(0, 1), 2));

    assertThat(tool.listClinics().truncated()).isTrue();
  }

  @Test
  void listSpecialties_shouldSearchActiveOnes_withTheTrimmedKeyword() {
    var found =
        new SpecialtyResponse(5L, "CXK", "Cơ xương khớp", "Khớp", true, Instant.EPOCH, null);
    when(specialties.list(eq("khớp"), eq(true), any())).thenReturn(new PageImpl<>(List.of(found)));

    var result = tool.listSpecialties("  khớp  ");

    assertThat(result.items())
        .containsExactly(new ClinicTool.Specialty(5L, "Cơ xương khớp", "Khớp"));
  }

  @Test
  void listSpecialties_shouldListEverything_whenTheKeywordIsBlank() {
    when(specialties.list(isNull(), eq(true), any())).thenReturn(new PageImpl<>(List.of()));

    assertThat(tool.listSpecialties("   ").items()).isEmpty();
    assertThat(tool.listSpecialties(null).items()).isEmpty();
  }

  @Test
  void listSpecialties_shouldCutAnOverlongKeyword_andBoundThePage() {
    when(specialties.list(any(), eq(true), any())).thenReturn(new PageImpl<>(List.of()));

    tool.listSpecialties("a".repeat(500));

    var keyword = ArgumentCaptor.forClass(String.class);
    var page = ArgumentCaptor.forClass(Pageable.class);
    verify(specialties).list(keyword.capture(), eq(true), page.capture());
    assertThat(keyword.getValue()).hasSize(100);
    assertThat(page.getValue().getPageSize()).isEqualTo(50);
  }
}

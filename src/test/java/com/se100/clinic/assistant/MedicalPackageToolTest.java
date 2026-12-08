package com.se100.clinic.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.se100.clinic.catalog.CatalogDtos.MedicalPackageSearchRequestDto;
import com.se100.clinic.catalog.MedicalPackageService;
import com.se100.clinic.catalog.enums.PackageStatus;
import com.se100.clinic.catalog.enums.TargetGender;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

class MedicalPackageToolTest {
  private final MedicalPackageService packages = mock(MedicalPackageService.class);
  private final MedicalPackageTool tool = new MedicalPackageTool(packages);

  @Test
  void searchPackages_shouldAskOnlyForOpenPackages_withEveryFilter() {
    when(packages.search(any(), any())).thenReturn(new PageImpl<>(List.of()));

    tool.searchPackages("  tim  ", TargetGender.FEMALE, 50, new BigDecimal("3000000"), 7L);

    assertThat(sentRequest())
        .isEqualTo(
            new MedicalPackageSearchRequestDto(
                "tim",
                PackageStatus.OPENING,
                TargetGender.FEMALE,
                null,
                50,
                50,
                List.of(7L),
                null,
                new BigDecimal("3000000")));
  }

  @Test
  void searchPackages_shouldLeaveOutWhatTheModelDidNotSay() {
    when(packages.search(any(), any())).thenReturn(new PageImpl<>(List.of()));

    tool.searchPackages(" ", null, null, null, null);

    assertThat(sentRequest())
        .isEqualTo(
            new MedicalPackageSearchRequestDto(
                null, PackageStatus.OPENING, null, null, null, null, null, null, null));
  }

  @Test
  void searchPackages_shouldReturnOnlyTheTenCheapest() {
    when(packages.search(any(), any())).thenReturn(new PageImpl<>(List.of()));

    tool.searchPackages(null, null, null, null, null);

    var page = ArgumentCaptor.forClass(Pageable.class);
    verify(packages).search(any(), page.capture());
    assertThat(page.getValue().getPageSize()).isEqualTo(10);
    assertThat(page.getValue().getSort().stream().map(Sort.Order::getProperty))
        .containsExactly("price", "name", "id");
  }

  private MedicalPackageSearchRequestDto sentRequest() {
    var request = ArgumentCaptor.forClass(MedicalPackageSearchRequestDto.class);
    verify(packages).search(request.capture(), any());
    return request.getValue();
  }
}

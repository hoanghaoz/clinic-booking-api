package com.se100.clinic.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.se100.clinic.catalog.CatalogBookingService;
import com.se100.clinic.catalog.CatalogBookingService.StandaloneService;
import com.se100.clinic.catalog.enums.TargetGender;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

class MedicalServiceToolTest {
  private final CatalogBookingService catalog = mock(CatalogBookingService.class);
  private final MedicalServiceTool tool = new MedicalServiceTool(catalog);

  private static StandaloneService service() {
    return new StandaloneService(
        UUID.randomUUID(),
        "Siêu âm bụng",
        new BigDecimal("200000"),
        20,
        TargetGender.BOTH,
        null,
        null);
  }

  @Test
  void listServices_shouldReturnTheBookableServices_inOneBoundedPageByName() {
    var found = service();
    when(catalog.listServices(any())).thenReturn(new PageImpl<>(List.of(found)));

    var result = tool.listServices();

    assertThat(result.items()).containsExactly(found);
    assertThat(result.truncated()).isFalse();
    var page = ArgumentCaptor.forClass(Pageable.class);
    verify(catalog).listServices(page.capture());
    assertThat(page.getValue()).isEqualTo(PageRequest.of(0, 50, Sort.by("name", "id")));
  }

  @Test
  void listServices_shouldSayWhenTheListIsCut() {
    when(catalog.listServices(any()))
        .thenReturn(new PageImpl<>(List.of(service()), PageRequest.of(0, 1), 2));

    assertThat(tool.listServices().truncated()).isTrue();
  }
}

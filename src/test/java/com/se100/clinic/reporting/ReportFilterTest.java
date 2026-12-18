package com.se100.clinic.reporting;

import static org.assertj.core.api.Assertions.*;

import com.se100.clinic.shared.error.BusinessException;
import java.time.*;
import org.junit.jupiter.api.Test;

class ReportFilterTest {
  Clock clock = Clock.fixed(Instant.parse("2026-12-15T18:00:00Z"), ZoneOffset.UTC);

  @Test
  void defaultsAndBoundariesUseVietnameseDayAndMondayWeek() {
    var f =
        new ReportFilter(null, null, null, null, null, null, null, null)
            .normalize(clock, ReportCode.REP_01);
    assertThat(f.toDate()).isEqualTo(LocalDate.of(2026, 12, 16));
    assertThat(f.fromDate()).isEqualTo(LocalDate.of(2026, 11, 17));
    assertThat(f.start()).isEqualTo(Instant.parse("2026-11-16T17:00:00Z"));
    assertThat(f.end()).isEqualTo(Instant.parse("2026-12-16T17:00:00Z"));
    assertThat(f.groupBy()).isEqualTo(ReportFilter.GroupBy.DAY);
  }

  @Test
  void rejectsInvertedOversizedAndUnsupportedFilters() {
    for (var dates :
        new LocalDate[][] {
          {LocalDate.of(2026, 2, 1), LocalDate.of(2026, 1, 1)},
          {LocalDate.of(2025, 1, 1), LocalDate.of(2026, 1, 2)}
        })
      assertThatThrownBy(
              () ->
                  new ReportFilter(dates[0], dates[1], null, null, null, null, null, null)
                      .normalize(clock, ReportCode.REP_06))
          .isInstanceOf(BusinessException.class);
    assertThatThrownBy(
            () ->
                new ReportFilter(null, null, null, 1L, null, null, null, null)
                    .normalize(clock, ReportCode.REP_06))
        .isInstanceOf(BusinessException.class);
    assertThatThrownBy(
            () ->
                new ReportFilter(null, null, -1L, null, null, null, null, null)
                    .normalize(clock, ReportCode.REP_06))
        .isInstanceOf(BusinessException.class);
    assertThatThrownBy(() -> ReportFilter.checkSize(5001)).isInstanceOf(BusinessException.class);
  }
}

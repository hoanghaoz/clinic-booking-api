package com.se100.clinic.reporting;

import com.se100.clinic.shared.annotation.AdminOnly;
import java.time.Clock;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReportingService {
  private final Map<ReportCode, ReportProvider> providers = new EnumMap<>(ReportCode.class);
  private final Clock clock;

  public ReportingService(List<ReportProvider> providers, Clock clock) {
    this.clock = clock;
    for (ReportProvider provider : providers) {
      for (ReportCode code : provider.codes()) {
        if (this.providers.putIfAbsent(code, provider) != null)
          throw new IllegalStateException("Duplicate report provider: " + code);
      }
    }
    if (this.providers.size() != ReportCode.values().length)
      throw new IllegalStateException("Missing report provider");
  }

  @AdminOnly
  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 30)
  public Report get(ReportCode code, ReportFilter filters) {
    Report report = providers.get(code).create(code, filters.normalize(clock, code));
    ReportFilter.checkSize(report.rows().size());
    return report;
  }
}

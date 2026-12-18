package com.se100.clinic.reporting;

import java.util.Set;

/** Other flows implement this contract instead of importing reporting repositories or entities. */
public interface ReportProvider {
  Set<ReportCode> codes();

  Report create(ReportCode code, ReportFilter filters);
}

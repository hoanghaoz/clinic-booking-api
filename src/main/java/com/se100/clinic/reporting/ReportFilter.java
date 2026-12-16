package com.se100.clinic.reporting;

import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.CommonErrorCode;
import com.se100.clinic.shared.error.FieldViolation;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;

/** The exact same normalized filters are used for JSON and both download formats. */
public record ReportFilter(
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
    Long clinicId,
    Long specialtyId,
    Long doctorId,
    GroupBy groupBy,
    UUID companyId,
    UUID contractId) {
  public static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
  public static final int MAX_ROWS = 5000;

  public enum GroupBy {
    DAY,
    WEEK,
    MONTH,
    YEAR
  }

  public ReportFilter normalize(Clock clock, ReportCode code) {
    LocalDate to = toDate == null ? LocalDate.now(clock.withZone(ZONE)) : toDate;
    LocalDate from = fromDate == null ? to.minusDays(29) : fromDate;
    if (from.isAfter(to) || ChronoUnit.DAYS.between(from, to) >= 366) {
      throw invalid("fromDate", "Khoảng ngày phải hợp lệ và không vượt quá 366 ngày");
    }
    if ((clinicId != null && clinicId <= 0)
        || (specialtyId != null && specialtyId <= 0)
        || (doctorId != null && doctorId <= 0)) {
      throw invalid("filters", "ID bộ lọc phải lớn hơn 0");
    }
    if (code != ReportCode.REP_01 && (specialtyId != null || doctorId != null || groupBy != null)) {
      throw invalid("filters", "Chuyên khoa, bác sĩ và groupBy chỉ áp dụng REP_01");
    }
    if (code != ReportCode.REP_05 && (companyId != null || contractId != null)) {
      throw invalid("filters", "Doanh nghiệp và hợp đồng chỉ áp dụng REP_05");
    }
    if ((code == ReportCode.REP_04 || code == ReportCode.REP_05) && clinicId != null) {
      throw invalid("clinicId", "Báo cáo này không lọc theo cơ sở");
    }
    return new ReportFilter(
        from,
        to,
        clinicId,
        specialtyId,
        doctorId,
        code == ReportCode.REP_01 ? (groupBy == null ? GroupBy.DAY : groupBy) : null,
        companyId,
        contractId);
  }

  public Instant start() {
    return fromDate.atStartOfDay(ZONE).toInstant();
  }

  public Instant end() {
    return toDate.plusDays(1).atStartOfDay(ZONE).toInstant();
  }

  public static void checkSize(int rows) {
    if (rows > MAX_ROWS) throw invalid("filters", "Báo cáo vượt 5.000 dòng, cần thu hẹp bộ lọc");
  }

  public static BusinessException invalid(String field, String message) {
    return new BusinessException(
        CommonErrorCode.VALIDATION_ERROR, message, List.of(new FieldViolation(field, message)));
  }
}

package com.se100.clinic.payment;

import static com.se100.clinic.reporting.Report.*;

import com.se100.clinic.reporting.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read API for reporting; amounts are actual successful cash movements, not invoice face values.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PaymentReportingService implements ReportProvider {
  private final NamedParameterJdbcTemplate jdbc;
  private final Clock clock;

  public BigDecimal invoicedForContract(Long contractId) {
    return jdbc.queryForObject(
        """
        select coalesce(sum(total_amount), 0) from invoices
        where contract_id = :id and payer = 'COMPANY' and status = 'ISSUED'
        """,
        Map.of("id", contractId),
        BigDecimal.class);
  }

  /** What the company has actually paid on the invoices of a contract. */
  public BigDecimal paidForContract(Long contractId) {
    return jdbc.queryForObject(
        """
        select coalesce(sum(p.amount), 0) from payments p join invoices i on i.id = p.invoice_id
        where i.contract_id = :id and i.payer = 'COMPANY' and p.status = 'SUCCEEDED'
        """,
        Map.of("id", contractId),
        BigDecimal.class);
  }

  @Override
  public Set<ReportCode> codes() {
    return Set.of(ReportCode.REP_02, ReportCode.REP_06);
  }

  private static final String EVENTS =
      """
      with events as (
        select p.invoice_id, p.method, p.amount as collected, 0::numeric as refunded
        from payments p where p.status = 'SUCCEEDED' and p.paid_at >= :start and p.paid_at < :end
        union all
        select p.invoice_id, p.method, 0::numeric, r.amount
        from refunds r join payments p on p.id = r.payment_id
        where r.status = 'SUCCEEDED' and p.status = 'SUCCEEDED'
          and r.refunded_at >= :start and r.refunded_at < :end
      )
      """;

  @Override
  public Report create(ReportCode code, ReportFilter f) {
    Map<String, Object> params =
        Map.of("start", Timestamp.from(f.start()), "end", Timestamp.from(f.end()));
    Map<String, Object> bindings = new HashMap<>(params);
    String clinic = "";
    if (f.clinicId() != null) {
      clinic = " and c.id = :clinic";
      bindings.put("clinic", f.clinicId());
    }
    if (code == ReportCode.REP_06) {
      var columns =
          List.of(
              text("clinicName", "Cơ sở"),
              text("method", "Hình thức thanh toán"),
              money("collected", "Đã thu"),
              money("refunded", "Đã hoàn"),
              money("netRevenue", "Doanh thu thuần"));
      var rows =
          jdbc.queryForList(
              EVENTS
                  + """
          select c.name as "clinicName", e.method,
                 sum(e.collected) as collected, sum(e.refunded) as refunded,
                 sum(e.collected - e.refunded) as "netRevenue"
          from events e join invoices i on i.id=e.invoice_id
          join appointments a on a.id=i.appointment_id
          join doctor_schedules ds on ds.id=a.schedule_id
          join rooms rm on rm.id=ds.room_id join clinics c on c.id=rm.clinic_id
          where i.status <> 'VOID'
          """
                  + clinic
                  + " group by c.id, c.name, e.method order by c.name, c.id, e.method limit 5001",
              bindings);
      return report(code, "Doanh thu theo cơ sở và hình thức thanh toán", f, columns, rows);
    }

    // Allocate actual money to base/additional fees proportionally, with the remainder on base.
    // Aggregate per invoice before joining, so split payments/refunds never multiply fee lines.
    var rows =
        jdbc.queryForList(
            EVENTS
                + """
        , cash as (select invoice_id, sum(collected-refunded) as net from events group by invoice_id),
        fees as (select invoice_id,
            coalesce(sum(line_total),0) as total,
            coalesce(sum(line_total) filter(where type='ADDITIONAL'),0) as additional
            from invoice_items where voided_at is null group by invoice_id),
        revenue as (
          select a.package_version_id, a.service_id,
                 sum(cash.net) as net,
                 sum(case when fees.total > 0 then round(cash.net * fees.additional / fees.total, 2) else 0 end) as additional
          from cash join invoices i on i.id=cash.invoice_id
          join appointments a on a.id=i.appointment_id
          join doctor_schedules ds on ds.id=a.schedule_id
          join rooms rm on rm.id=ds.room_id join clinics c on c.id=rm.clinic_id
          left join fees on fees.invoice_id=i.id where i.status <> 'VOID'
        """
                + clinic
                + """
          group by a.package_version_id, a.service_id
        ), bookings as (
          select a.package_version_id, a.service_id, count(*) as bookings
          from appointments a join doctor_schedules ds on ds.id=a.schedule_id
          join rooms rm on rm.id=ds.room_id join clinics c on c.id=rm.clinic_id
          where a.start_at >= :start and a.start_at < :end
            and a.status in ('CONFIRMED','CHECKED_IN','COMPLETED','NO_SHOW')
        """
                + clinic
                + """
          group by a.package_version_id, a.service_id
        ), products as (
          select package_version_id, service_id from revenue union select package_version_id, service_id from bookings
        )
        select case when p.package_version_id is null then 'SERVICE' else 'PACKAGE' end as kind,
               coalesce(pv.name, ms.name, 'Khác') as name,
               coalesce(b.bookings,0) as bookings,
               coalesce(r.net-r.additional,0) as "baseRevenue",
               coalesce(r.additional,0) as "additionalRevenue", coalesce(r.net,0) as "netRevenue"
        from products p
        left join revenue r on r.package_version_id is not distinct from p.package_version_id and r.service_id is not distinct from p.service_id
        left join bookings b on b.package_version_id is not distinct from p.package_version_id and b.service_id is not distinct from p.service_id
        left join package_versions pv on pv.id=p.package_version_id
        left join medical_services ms on ms.id=p.service_id
        order by bookings desc, name, p.package_version_id, p.service_id limit 5001
        """,
            bindings);
    var columns =
        List.of(
            text("kind", "Loại"),
            text("name", "Gói / dịch vụ"),
            number("bookings", "Lượt đặt"),
            money("baseRevenue", "Doanh thu phí gốc"),
            money("additionalRevenue", "Doanh thu phát sinh"),
            money("netRevenue", "Doanh thu thuần"));
    Report mix = report(code, "Gói khám và cơ cấu doanh thu", f, columns, rows);
    mix.totals().putAll(shares(rows));
    return mix;
  }

  /**
   * Splits net revenue into packages, services booked on their own and services added during a
   * visit. The last share is what remains of 100, so rounding never breaks the total.
   */
  private static Map<String, Object> shares(List<Map<String, Object>> rows) {
    BigDecimal packages = BigDecimal.ZERO;
    BigDecimal services = BigDecimal.ZERO;
    BigDecimal net = BigDecimal.ZERO;
    for (Map<String, Object> row : rows) {
      BigDecimal base = new BigDecimal(row.get("baseRevenue").toString());
      if ("PACKAGE".equals(row.get("kind"))) packages = packages.add(base);
      else services = services.add(base);
      net = net.add(new BigDecimal(row.get("netRevenue").toString()));
    }
    // Refunds can outweigh collections in a period; a share of that means nothing.
    if (net.signum() <= 0) {
      return row(
          "packagePercent",
          BigDecimal.ZERO,
          "servicePercent",
          BigDecimal.ZERO,
          "additionalPercent",
          BigDecimal.ZERO);
    }
    BigDecimal packageShare = percent(packages, net);
    BigDecimal serviceShare = percent(services, net);
    return row(
        "packagePercent",
        packageShare,
        "servicePercent",
        serviceShare,
        "additionalPercent",
        BigDecimal.valueOf(100).subtract(packageShare).subtract(serviceShare));
  }

  private static BigDecimal percent(BigDecimal part, BigDecimal whole) {
    return part.multiply(BigDecimal.valueOf(100)).divide(whole, 2, RoundingMode.HALF_UP);
  }

  private Report report(
      ReportCode code,
      String title,
      ReportFilter f,
      List<Column> columns,
      List<Map<String, Object>> rows) {
    ReportFilter.checkSize(rows.size());
    return new Report(code, title, f, clock.instant(), columns, rows, sums(columns, rows));
  }
}

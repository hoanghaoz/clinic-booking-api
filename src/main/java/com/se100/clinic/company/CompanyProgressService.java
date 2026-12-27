package com.se100.clinic.company;

import static com.se100.clinic.reporting.Report.*;

import com.se100.clinic.company.CompanyDtos.Actor;
import com.se100.clinic.company.CompanyProgressDtos.*;
import com.se100.clinic.examination.ExaminationReportingService;
import com.se100.clinic.payment.PaymentReportingService;
import com.se100.clinic.reporting.*;
import com.se100.clinic.shared.annotation.AdminOnly;
import java.time.Clock;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 30)
public class CompanyProgressService implements ReportProvider {
  private final CompanyService companies;
  private final CorporateContractRepository contracts;
  private final CompanyProgressRepository repository;
  private final ExaminationReportingService examinations;
  private final PaymentReportingService payments;
  private final Clock clock;

  public Progress progress(UUID companyId, UUID contractId, Actor actor) {
    companies.contract(
        companyId, contractId, actor); // Ownership first, including expired contracts.
    CorporateContract contract = contracts.findByPublicId(contractId).orElseThrow();
    return load(contract, null).summary();
  }

  public Page<MemberProgress> members(UUID companyId, UUID contractId, Actor actor, Pageable page) {
    companies.contract(companyId, contractId, actor);
    var data = load(contracts.findByPublicId(contractId).orElseThrow(), null).members();
    int start = (int) Math.min(page.getOffset(), data.size());
    int end = Math.min(start + page.getPageSize(), data.size());
    return new PageImpl<>(data.subList(start, end), page, data.size());
  }

  private record Snapshot(Progress summary, List<MemberProgress> members) {}

  private Snapshot load(CorporateContract contract, ReportFilter filters) {
    var people = repository.members(contract.getId());
    ReportFilter.checkSize(people.size());
    Set<Long> ids = new HashSet<>();
    people.forEach(p -> ids.addAll(p.appointments()));
    // Bound IN parameters and work even if a person has many cancelled/rebooked appointments.
    if (ids.size() > 20000)
      throw ReportFilter.invalid("contractId", "Hợp đồng vượt giới hạn 20.000 lịch hẹn");
    var completed =
        examinations.completedAppointments(
            ids, filters == null ? null : filters.start(), filters == null ? null : filters.end());
    var members =
        people.stream()
            .map(
                p ->
                    new MemberProgress(
                        p.publicId(),
                        p.employeeCode(),
                        p.fullName(),
                        p.scheduled(),
                        p.appointments().stream().anyMatch(completed::contains)))
            .toList();
    long done = members.stream().filter(MemberProgress::completed).count();
    return new Snapshot(
        new Progress(
            contract.getPublicId(),
            contract.getCode(),
            members.size(),
            members.stream().filter(MemberProgress::scheduled).count(),
            done,
            members.size() - done,
            repository.value(contract.getId()),
            payments.invoicedForContract(contract.getId()),
            payments.paidForContract(contract.getId()),
            clock.instant()),
        members);
  }

  @Override
  public Set<ReportCode> codes() {
    return Set.of(ReportCode.REP_05);
  }

  @Override
  @AdminOnly
  public Report create(ReportCode code, ReportFilter filters) {
    var ids = repository.contracts(filters);
    ReportFilter.checkSize(ids.size());
    // Fail explicitly rather than generating an unbounded sequence of detailed contract scans.
    if (ids.size() > 200)
      throw ReportFilter.invalid(
          "companyId", "Tối đa 200 hợp đồng mỗi báo cáo, cần lọc doanh nghiệp");
    List<Map<String, Object>> rows = new ArrayList<>();
    for (UUID id : ids) {
      CorporateContract contract = contracts.findByPublicId(id).orElseThrow();
      Progress p = load(contract, filters).summary();
      rows.add(
          row(
              "contractCode",
              p.contractCode(),
              "companyName",
              contract.getCompany().getName(),
              "registered",
              p.registered(),
              "scheduled",
              p.scheduled(),
              "completed",
              p.completed(),
              "notExamined",
              p.notExamined(),
              "contractValue",
              p.contractValue(),
              "invoicedAmount",
              p.invoicedAmount(),
              "paidAmount",
              p.paidAmount()));
    }
    var columns =
        List.of(
            text("contractCode", "Hợp đồng"),
            text("companyName", "Doanh nghiệp"),
            number("registered", "Đăng ký"),
            number("scheduled", "Đã xếp lịch"),
            number("completed", "Đã khám"),
            number("notExamined", "Chưa khám"),
            money("contractValue", "Giá trị đăng ký"),
            money("invoicedAmount", "Đã xuất hóa đơn"),
            money("paidAmount", "Đã trả"));
    return new Report(
        code,
        "Số nhân viên đã khám theo hợp đồng",
        filters,
        clock.instant(),
        columns,
        rows,
        sums(columns, rows));
  }
}

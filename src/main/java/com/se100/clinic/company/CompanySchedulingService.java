package com.se100.clinic.company;

import com.se100.clinic.company.CompanyDtos.Actor;
import com.se100.clinic.company.CompanyDtos.BatchScheduleRequest;
import com.se100.clinic.company.CompanyDtos.ScheduleResult;
import com.se100.clinic.company.CompanyDtos.ScheduleRow;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.CommonErrorCode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

/** Each employee commits independently; a full slot does not roll back other employees. */
@Service
@Validated
@RequiredArgsConstructor
public class CompanySchedulingService {
  private final CompanyService companies;

  public List<ScheduleResult> schedule(
      UUID companyId,
      UUID contractId,
      Long packageId,
      @NotNull @Valid BatchScheduleRequest request,
      Actor actor) {
    companies.authorizePackage(companyId, contractId, packageId, actor);
    Set<Long> ids = new HashSet<>();
    for (ScheduleRow row : request.employees()) {
      if (!ids.add(row.memberId())) {
        throw CompanyService.invalid(
            "employees", "Không xếp một nhân viên nhiều lần trong cùng yêu cầu");
      }
    }
    List<ScheduleResult> result = new ArrayList<>();
    for (ScheduleRow row : request.employees()) {
      try {
        result.add(
            new ScheduleResult(
                row.memberId(),
                companies.schedule(
                    companyId, contractId, packageId, row.memberId(), row.booking(), actor),
                null,
                null));
      } catch (BusinessException e) {
        result.add(
            new ScheduleResult(row.memberId(), null, e.getErrorCode().code(), e.getMessage()));
      } catch (ConcurrencyFailureException | DataIntegrityViolationException e) {
        result.add(
            new ScheduleResult(
                row.memberId(),
                null,
                CommonErrorCode.CONFLICT.code(),
                "Dữ liệu vừa thay đổi, tải lại và thử lại"));
      }
    }
    return result;
  }
}

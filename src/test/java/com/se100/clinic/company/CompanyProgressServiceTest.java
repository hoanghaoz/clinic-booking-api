package com.se100.clinic.company;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.se100.clinic.auth.enums.UserRole;
import com.se100.clinic.company.CompanyDtos.Actor;
import com.se100.clinic.examination.ExaminationReportingService;
import com.se100.clinic.payment.PaymentReportingService;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class CompanyProgressServiceTest {
  CompanyService companies = mock(CompanyService.class);
  CorporateContractRepository contracts = mock(CorporateContractRepository.class);
  CompanyProgressRepository repository = mock(CompanyProgressRepository.class);
  ExaminationReportingService examinations = mock(ExaminationReportingService.class);
  PaymentReportingService payments = mock(PaymentReportingService.class);
  CompanyProgressService service =
      new CompanyProgressService(
          companies, contracts, repository, examinations, payments, Clock.systemUTC());

  @Test
  void ownershipIsCheckedBeforeReadingEmployeesOrMoney() {
    UUID company = UUID.randomUUID(), contract = UUID.randomUUID();
    var actor = new Actor(1L, UserRole.COMPANY);
    doThrow(new IllegalStateException("forbidden"))
        .when(companies)
        .contract(company, contract, actor);
    assertThatThrownBy(() -> service.progress(company, contract, actor)).hasMessage("forbidden");
    verifyNoInteractions(contracts, repository, examinations, payments);
  }

  @Test
  void countsEachEmployeeOnceAndOnlyCompletedMedicalVisitsCount() {
    UUID company = UUID.randomUUID();
    var contract = new CorporateContract();
    contract.setId(9L);
    contract.setCode("HD-1");
    var actor = new Actor(1L, UserRole.ADMIN);
    when(contracts.findByPublicId(contract.getPublicId())).thenReturn(Optional.of(contract));
    when(repository.members(9L))
        .thenReturn(
            List.of(
                new CompanyProgressRepository.Member(
                    1L, UUID.randomUUID(), "A", "A", true, Set.of(10L, 11L)),
                new CompanyProgressRepository.Member(
                    2L, UUID.randomUUID(), "B", "B", false, Set.of(12L)),
                new CompanyProgressRepository.Member(
                    3L, UUID.randomUUID(), "C", "C", true, Set.of(13L))));
    when(examinations.completedAppointments(Set.of(10L, 11L, 12L, 13L), null, null))
        .thenReturn(Set.of(10L, 11L));
    when(repository.value(9L)).thenReturn(new BigDecimal("300000"));
    when(payments.invoicedForContract(9L)).thenReturn(new BigDecimal("100000"));
    var p = service.progress(company, contract.getPublicId(), actor);
    assertThat(p.registered()).isEqualTo(3);
    assertThat(p.completed()).isOne();
    assertThat(p.scheduled()).isEqualTo(2);
    assertThat(p.notExamined()).isEqualTo(2);
    assertThat(p.invoicedAmount()).isEqualByComparingTo("100000");
  }
}

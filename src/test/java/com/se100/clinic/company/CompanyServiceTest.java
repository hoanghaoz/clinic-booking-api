package com.se100.clinic.company;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.se100.clinic.appointment.AppointmentBookingService;
import com.se100.clinic.auth.AuthenticatedUserService;
import com.se100.clinic.auth.enums.UserRole;
import com.se100.clinic.catalog.CatalogBookingService;
import com.se100.clinic.company.CompanyDtos.*;
import com.se100.clinic.company.enums.*;
import com.se100.clinic.patient.PatientDtos.PatientCreateRequest;
import com.se100.clinic.patient.PatientService;
import com.se100.clinic.patient.enums.*;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.CommonErrorCode;
import jakarta.persistence.EntityManager;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CompanyServiceTest {
  @Mock CompanyRepository companies;
  @Mock CompanyUserRepository links;
  @Mock CorporateContractRepository contracts;
  @Mock ContractPackageRepository packages;
  @Mock ContractMemberRepository members;
  @Mock AuthenticatedUserService users;
  @Mock CatalogBookingService catalog;
  @Mock PatientService patients;
  @Mock AppointmentBookingService booking;
  @Mock CompanyBookingPolicyService policy;
  @Mock EntityManager em;
  CompanyService service;
  Company company;
  CorporateContract contract;
  ContractPackage item;
  Actor hr = new Actor(10L, UserRole.COMPANY);

  @BeforeEach
  void setup() {
    Clock clock = Clock.fixed(Instant.parse("2026-12-05T00:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh"));
    service =
        new CompanyService(
            companies, links, contracts, packages, members, users, catalog, patients, booking,
            policy, em, clock);
    company = new Company();
    company.setId(1L);
    contract = new CorporateContract();
    contract.setId(2L);
    contract.setCompany(company);
    contract.setStatus(CorporateContractStatus.ACTIVE);
    contract.setStartsOn(LocalDate.of(2026, 12, 1));
    contract.setEndsOn(LocalDate.of(2026, 12, 31));
    item = new ContractPackage();
    item.setId(3L);
    item.setContract(contract);
    item.setMaxParticipants(1);
  }

  private void scope() {
    when(companies.findByPublicId(company.getPublicId())).thenReturn(Optional.of(company));
    when(links.existsByIdCompanyIdAndIdUserIdAndActiveTrue(1L, 10L)).thenReturn(true);
    when(contracts.lockByPublicId(contract.getPublicId())).thenReturn(Optional.of(contract));
    when(packages.findByIdAndContract(3L, contract)).thenReturn(Optional.of(item));
  }

  @Test
  void rejectsOtherCompanyBeforeReadingItsContract() {
    when(companies.findByPublicId(company.getPublicId())).thenReturn(Optional.of(company));
    assertThatThrownBy(() -> service.contract(company.getPublicId(), contract.getPublicId(), hr))
        .isInstanceOfSatisfying(
            BusinessException.class,
            e -> assertThat(e.getErrorCode()).isEqualTo(CommonErrorCode.FORBIDDEN));
    verifyNoInteractions(contracts);
  }

  @Test
  void onlyAdminCanManageCompanyAndContracts() {
    for (UserRole role :
        new UserRole[] {
          UserRole.COMPANY, UserRole.PATIENT, UserRole.DOCTOR, UserRole.MEDICAL_STAFF
        }) {
      assertThatThrownBy(
              () ->
                  service.create(
                      new CompanyRequest(
                          "A", "A", "1", "addr", null, null, null, CompanyStatus.ACTIVE),
                      new Actor(1L, role)))
          .isInstanceOfSatisfying(
              BusinessException.class,
              e -> assertThat(e.getErrorCode()).isEqualTo(CommonErrorCode.FORBIDDEN));
    }
    verifyNoInteractions(companies);
  }

  @Test
  void inactiveAndOutOfDateContractsRejectEnrollmentBeforePatientWrites() {
    scope();
    contract.setEndsOn(LocalDate.of(2026, 12, 4));
    assertThatThrownBy(() -> enroll(List.of(row("E1"))))
        .isInstanceOfSatisfying(
            BusinessException.class,
            e ->
                assertThat(e.getErrorCode())
                    .isEqualTo(CompanyErrorCode.CORPORATE_CONTRACT_INACTIVE));
    verifyNoInteractions(patients);
  }

  @Test
  void duplicateRowsAreRejectedBeforeCreatingProfiles() {
    scope();
    assertThatThrownBy(() -> enroll(List.of(row("E1"), row("E1"))))
        .isInstanceOf(BusinessException.class);
    verifyNoInteractions(patients);
  }

  @Test
  void capacityIsCheckedUnderLockedContract() {
    scope();
    when(patients.resolveCorporatePatient(any()))
        .thenReturn(
            new PatientService.CorporatePatient(
                9L, UUID.randomUUID(), "Test", PatientClass.PERSONAL));
    when(members.countByContractPackageAndStatus(item, ContractMemberStatus.ENROLLED))
        .thenReturn(1L);
    assertThatThrownBy(() -> enroll(List.of(row("E1"))))
        .isInstanceOfSatisfying(
            BusinessException.class,
            e ->
                assertThat(e.getErrorCode())
                    .isEqualTo(CompanyErrorCode.CONTRACT_CAPACITY_EXCEEDED));
    verify(contracts).lockByPublicId(contract.getPublicId());
    verify(members, never()).saveAndFlush(any());
  }

  @Test
  void reimportIsIdempotentEvenWhenPackageIsFull() {
    scope();
    var patient =
        new PatientService.CorporatePatient(9L, UUID.randomUUID(), "Test", PatientClass.COMPANY);
    when(patients.resolveCorporatePatient(any())).thenReturn(patient);
    when(patients.corporatePatient(9L)).thenReturn(patient);
    ContractMember member = new ContractMember();
    member.setId(5L);
    member.setContractPackage(item);
    member.setPatientId(9L);
    member.setEmployeeCode("E1");
    when(members.findByContractPackageAndPatientId(item, 9L)).thenReturn(Optional.of(member));
    when(members.findByContractPackageAndEmployeeCode(item, "E1")).thenReturn(Optional.of(member));
    var result = enroll(List.of(row("E1")));
    assertThat(result.created()).isZero();
    assertThat(result.unchanged()).isOne();
    verify(members, never()).saveAndFlush(any());
  }

  @Test
  void existingBookingPreventsCancellation() {
    scope();
    ContractMember member = new ContractMember();
    member.setPatientId(9L);
    when(members.findByIdAndContractPackage(5L, item)).thenReturn(Optional.of(member));
    when(booking.hasCorporateAppointment(5L)).thenReturn(true);
    assertThatThrownBy(
            () -> service.cancelMember(company.getPublicId(), contract.getPublicId(), 3L, 5L, hr))
        .isInstanceOfSatisfying(
            BusinessException.class,
            e ->
                assertThat(e.getErrorCode())
                    .isEqualTo(CompanyErrorCode.CONTRACT_MEMBER_ALREADY_BOOKED));
    assertThat(member.getStatus()).isEqualTo(ContractMemberStatus.ENROLLED);
  }

  private ImportResponse enroll(List<EmployeeRow> rows) {
    return service.enroll(
        company.getPublicId(), contract.getPublicId(), 3L, new ImportRequest(rows), hr);
  }

  private EmployeeRow row(String code) {
    return new EmployeeRow(
        code,
        new PatientCreateRequest(
            "Test",
            LocalDate.of(1990, 1, 1),
            Gender.MALE,
            "0901234567",
            null,
            "addr",
            IdentityType.CCCD,
            "079123456789",
            "VN"));
  }
}

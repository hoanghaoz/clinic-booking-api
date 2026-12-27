package com.se100.clinic.company;

import com.se100.clinic.company.enums.ContractMemberStatus;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface ContractMemberRepository extends JpaRepository<ContractMember, Long> {
  Optional<ContractMember> findByIdAndContractPackage(Long id, ContractPackage contractPackage);

  Optional<ContractMember> findByContractPackageAndPatientId(
      ContractPackage contractPackage, Long patientId);

  Optional<ContractMember> findByContractPackageAndEmployeeCode(
      ContractPackage contractPackage, String employeeCode);

  long countByContractPackageAndStatus(
      ContractPackage contractPackage, ContractMemberStatus status);

  /**
   * Reads the patient and appointment tables directly (as {@code CompanyProgressRepository} does):
   * filtering and paging must happen in one query.
   *
   * @param keyword lower-case LIKE pattern, {@code %} for all
   * @param statuses never empty
   * @param scheduled null = all; same rule as {@code AppointmentRepository#findCorporateBooking}
   */
  @Query(
      """
      select m from ContractMember m
      where m.contractPackage = :contractPackage
        and m.status in :statuses
        and (lower(m.employeeCode) like :keyword escape '\\'
          or exists (
            select p.id from Patient p
            where p.id = m.patientId and lower(p.fullName) like :keyword escape '\\'))
        and (:scheduled is null
          or (:scheduled = true and exists (
            select a.id from Appointment a
            where a.contractMemberId = m.id and a.status not in ('CANCELLED', 'EXPIRED')))
          or (:scheduled = false and not exists (
            select a.id from Appointment a
            where a.contractMemberId = m.id and a.status not in ('CANCELLED', 'EXPIRED'))))
      """)
  Page<ContractMember> search(
      ContractPackage contractPackage,
      String keyword,
      Collection<ContractMemberStatus> statuses,
      Boolean scheduled,
      Pageable pageable);

  List<ContractMember> findByContractPackageContract(CorporateContract contract);

  /** Whether this person has been on any of the company's lists. */
  boolean existsByContractPackage_Contract_CompanyAndPatientId(Company company, Long patientId);
}

package com.se100.clinic.company;

import com.se100.clinic.company.enums.ContractMemberStatus;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

interface ContractMemberRepository extends JpaRepository<ContractMember, Long> {
  Optional<ContractMember> findByIdAndContractPackage(Long id, ContractPackage contractPackage);

  Optional<ContractMember> findByContractPackageAndPatientId(
      ContractPackage contractPackage, Long patientId);

  Optional<ContractMember> findByContractPackageAndEmployeeCode(
      ContractPackage contractPackage, String employeeCode);

  long countByContractPackageAndStatus(
      ContractPackage contractPackage, ContractMemberStatus status);

  Page<ContractMember> findByContractPackage(ContractPackage contractPackage, Pageable pageable);

  List<ContractMember> findByContractPackageContract(CorporateContract contract);
}

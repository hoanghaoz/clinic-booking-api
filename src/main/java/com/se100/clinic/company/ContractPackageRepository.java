package com.se100.clinic.company;

import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

interface ContractPackageRepository extends JpaRepository<ContractPackage, Long> {
  Optional<ContractPackage> findByIdAndContract(Long id, CorporateContract contract);

  Page<ContractPackage> findByContract(CorporateContract contract, Pageable pageable);
}

package com.se100.clinic.company;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface CorporateContractRepository extends JpaRepository<CorporateContract, Long> {
  Optional<CorporateContract> findByPublicId(UUID publicId);

  Page<CorporateContract> findByCompany(Company company, Pageable pageable);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select c from CorporateContract c where c.publicId = :id")
  Optional<CorporateContract> lockByPublicId(UUID id);
}

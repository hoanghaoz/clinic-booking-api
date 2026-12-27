package com.se100.clinic.company;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

interface CompanyUserRepository extends JpaRepository<CompanyUser, CompanyUserId> {
  boolean existsByIdCompanyIdAndIdUserIdAndActiveTrue(Long companyId, Long userId);

  List<CompanyUser> findByIdCompanyId(Long companyId);
}

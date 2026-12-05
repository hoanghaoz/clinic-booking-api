package com.se100.clinic.company;

import org.springframework.data.jpa.repository.JpaRepository;

interface CompanyUserRepository extends JpaRepository<CompanyUser, CompanyUserId> {
  boolean existsByIdCompanyIdAndIdUserIdAndActiveTrue(Long companyId, Long userId);
}

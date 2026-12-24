package com.se100.clinic.doctor;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

/** package-private — only {@link DoctorService} uses it (same rule as SpecialtyRepository). */
interface DoctorRepository extends JpaRepository<Doctor, Long>, JpaSpecificationExecutor<Doctor> {

  boolean existsByCode(String code);

  boolean existsByUserId(Long userId);

  Optional<Doctor> findByUserId(Long userId);

  @Query("select d.userId from Doctor d")
  List<Long> findLinkedUserIds();
}

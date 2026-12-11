package com.se100.clinic.examination;

import com.se100.clinic.examination.enums.MedicalVisitStatus;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

interface MedicalVisitRepository extends JpaRepository<MedicalVisit, Long> {

  Optional<MedicalVisit> findByPublicId(UUID publicId);

  Page<MedicalVisit> findByPatientIdAndStatusNot(
      Long patientId, MedicalVisitStatus status, Pageable pageable);
}

package com.se100.clinic.examination;

import com.se100.clinic.examination.enums.MedicalVisitStatus;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface MedicalVisitRepository extends JpaRepository<MedicalVisit, Long> {

  Optional<MedicalVisit> findByPublicId(UUID publicId);

  /**
   * The visit, locked for the caller. Closing a visit and ordering one more service both take this
   * lock, so a fee cannot slip in between the settlement check and the close.
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select v from MedicalVisit v where v.publicId = :publicId")
  Optional<MedicalVisit> findForUpdateByPublicId(UUID publicId);

  Page<MedicalVisit> findByPatientIdAndStatusNot(
      Long patientId, MedicalVisitStatus status, Pageable pageable);
}

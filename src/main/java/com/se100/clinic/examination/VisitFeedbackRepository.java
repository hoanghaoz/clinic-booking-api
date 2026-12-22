package com.se100.clinic.examination;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

interface VisitFeedbackRepository extends JpaRepository<VisitFeedback, Long> {

  Optional<VisitFeedback> findByVisitId(Long visitId);
}

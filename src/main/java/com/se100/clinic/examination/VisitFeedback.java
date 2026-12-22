package com.se100.clinic.examination;

import com.se100.clinic.shared.BaseAuditEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** A patient's rating of the doctor and the service of one completed visit (EXT-13). */
@Entity
@Table(name = "visit_feedbacks")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class VisitFeedback extends BaseAuditEntity {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "public_id", nullable = false, unique = true)
  private UUID publicId = UUID.randomUUID();

  @Column(name = "visit_id", nullable = false, unique = true)
  private Long visitId;

  @Column(name = "patient_id", nullable = false)
  private Long patientId;

  @Column(name = "doctor_id", nullable = false)
  private Long doctorId;

  @Column(name = "clinic_id", nullable = false)
  private Long clinicId;

  @Column(name = "doctor_rating", nullable = false)
  private Short doctorRating;

  @Column(name = "service_rating", nullable = false)
  private Short serviceRating;

  @Column(name = "comment", columnDefinition = "text")
  private String comment;
}

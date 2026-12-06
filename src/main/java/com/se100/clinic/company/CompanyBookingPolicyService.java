package com.se100.clinic.company;

import com.se100.clinic.company.CompanyDtos.BookingTerms;
import com.se100.clinic.company.enums.CompanyStatus;
import com.se100.clinic.company.enums.ContractMemberStatus;
import com.se100.clinic.company.enums.CorporateContractStatus;
import com.se100.clinic.patient.PatientPricingService;
import com.se100.clinic.patient.PatientService;
import com.se100.clinic.patient.enums.PatientClass;
import com.se100.clinic.shared.error.ConflictException;
import com.se100.clinic.shared.error.NotFoundException;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read-only booking interface, independent of the company API and booking implementation. */
@Service
@RequiredArgsConstructor
public class CompanyBookingPolicyService {
  private final ContractMemberRepository members;
  private final EntityManager em;
  private final PatientService patients;
  private final PatientPricingService pricing;
  private final Clock clock;

  @Transactional(readOnly = true)
  public BookingTerms requireVisit(Long memberId, LocalDate visitDate) {
    ContractMember member =
        members
            .findById(memberId)
            .orElseThrow(
                () ->
                    new NotFoundException(
                        CompanyErrorCode.CONTRACT_MEMBER_NOT_FOUND,
                        "Không tìm thấy nhân viên hợp đồng"));
    ContractPackage item = member.getContractPackage();
    CorporateContract contract = item.getContract();
    LocalDate today = LocalDate.now(clock);
    if (member.getStatus() != ContractMemberStatus.ENROLLED
        || contract.getStatus() != CorporateContractStatus.ACTIVE
        || contract.getCompany().getStatus() != CompanyStatus.ACTIVE
        || today.isBefore(contract.getStartsOn())
        || today.isAfter(contract.getEndsOn())) {
      throw new ConflictException(
          CompanyErrorCode.CORPORATE_CONTRACT_INACTIVE,
          "Hợp đồng hoặc đăng ký nhân viên không còn hiệu lực");
    }
    if (visitDate.isBefore(contract.getStartsOn()) || visitDate.isAfter(contract.getEndsOn())) {
      throw new ConflictException(
          CompanyErrorCode.CORPORATE_DATE_OUTSIDE_CONTRACT,
          "Ngày khám phải nằm trong thời hạn hợp đồng");
    }
    return new BookingTerms(
        memberId,
        member.getPatientId(),
        item.getPackageVersionId(),
        item.getAgreedPrice(),
        item.getDepositRequired(),
        pricing.priority(
            patients.corporatePatient(member.getPatientId()).patientClass(),
            contract.getBookingPriority()),
        contract.getStartsOn(),
        contract.getEndsOn());
  }

  @Transactional(readOnly = true)
  public int priorityForPatient(Long patientId) {
    Integer maximum =
        em.createQuery(
                """
        select max(c.bookingPriority) from ContractMember m join m.contractPackage p
        join p.contract c where m.patientId = :patient and m.status = 'ENROLLED'
        and c.status = 'ACTIVE' and c.company.status = 'ACTIVE'
        and c.startsOn <= :today and c.endsOn >= :today
        """,
                Integer.class)
            .setParameter("patient", patientId)
            .setParameter("today", LocalDate.now(clock))
            .getSingleResult();
    return pricing.priority(
        patients.corporatePatient(patientId).patientClass(), maximum == null ? 0 : maximum);
  }

  @Transactional
  public void refreshPatientClass(Long patientId) {
    patients.lockCorporatePatient(patientId);
    patients.setCorporateMembership(patientId, hasActiveMembership(patientId));
  }

  @Transactional(readOnly = true)
  public PatientClass effectiveClass(Long patientId, PatientClass stored) {
    if (stored == PatientClass.VIP) {
      return stored;
    }
    return hasActiveMembership(patientId) ? PatientClass.COMPANY : PatientClass.PERSONAL;
  }

  private boolean hasActiveMembership(Long patientId) {
    Long count =
        em.createQuery(
                """
        select count(m) from ContractMember m join m.contractPackage p join p.contract c
        where m.patientId = :patient and m.status = 'ENROLLED'
        and c.status = 'ACTIVE' and c.company.status = 'ACTIVE'
        and c.startsOn <= :today and c.endsOn >= :today
        """,
                Long.class)
            .setParameter("patient", patientId)
            .setParameter("today", LocalDate.now(clock))
            .getSingleResult();
    return count > 0;
  }

  @Transactional(readOnly = true)
  public List<Long> enrolledPatientIds() {
    return em.createQuery(
            "select distinct m.patientId from ContractMember m order by m.patientId", Long.class)
        .getResultList();
  }
}

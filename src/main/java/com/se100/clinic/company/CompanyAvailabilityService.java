package com.se100.clinic.company;

import com.se100.clinic.appointment.BookingDtos.Availability;
import com.se100.clinic.catalog.CatalogBookingService;
import com.se100.clinic.catalog.enums.TargetGender;
import com.se100.clinic.company.CompanyDtos.Actor;
import com.se100.clinic.company.CompanyDtos.QuoteResponse;
import com.se100.clinic.patient.PatientBookingService;
import com.se100.clinic.schedule.ScheduleAvailabilityService;
import com.se100.clinic.shared.error.CommonErrorCode;
import com.se100.clinic.shared.error.NotFoundException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CompanyAvailabilityService {
  private final CompanyService companies;
  private final CatalogBookingService catalog;
  private final PatientBookingService patients;
  private final ScheduleAvailabilityService schedules;
  private final Clock clock;

  public QuoteResponse quote(
      UUID companyId, UUID contractId, Long packageId, Long memberId, Actor actor) {
    var terms = companies.bookingTerms(companyId, contractId, packageId, memberId, actor);
    var product = catalog.contractPackageForAvailability(terms.packageVersionId());
    var reference = catalog.contractPackageReference(terms.packageVersionId());
    return new QuoteResponse(
        terms.agreedPrice(),
        terms.depositRequired(),
        terms.priority(),
        terms.startsOn(),
        terms.endsOn(),
        reference.packagePublicId(),
        product.version(),
        product.durationMinutes());
  }

  public Page<Availability> available(
      UUID companyId,
      UUID contractId,
      Long packageId,
      Long memberId,
      Actor actor,
      Long clinicId,
      Long doctorId,
      LocalDate fromDate,
      LocalDate toDate,
      Pageable page) {
    var terms = companies.bookingTerms(companyId, contractId, packageId, memberId, actor);
    if (fromDate.isAfter(toDate) || ChronoUnit.DAYS.between(fromDate, toDate) > 366) {
      throw CompanyService.invalid("toDate", "Khoảng ngày phải đúng thứ tự và không quá 366 ngày");
    }
    var product = catalog.contractPackageForAvailability(terms.packageVersionId());
    var patient =
        patients
            .forPatient(terms.patientId())
            .orElseThrow(
                () -> new NotFoundException(CommonErrorCode.NOT_FOUND, "Không tìm thấy bệnh nhân"));
    LocalDate first = fromDate.isBefore(terms.startsOn()) ? terms.startsOn() : fromDate;
    if (first.isBefore(LocalDate.now(clock))) {
      first = LocalDate.now(clock);
    }
    LocalDate last = toDate.isAfter(terms.endsOn()) ? terms.endsOn() : toDate;
    if (product.minAge() != null
        && first.isBefore(patient.dateOfBirth().plusYears(product.minAge()))) {
      first = patient.dateOfBirth().plusYears(product.minAge());
    }
    if (product.maxAge() != null
        && !last.isBefore(patient.dateOfBirth().plusYears(product.maxAge() + 1L))) {
      last = patient.dateOfBirth().plusYears(product.maxAge() + 1L).minusDays(1);
    }
    if (first.isAfter(last)
        || (product.target() != TargetGender.BOTH
            && !product.target().name().equals(patient.gender().name()))) {
      return Page.empty(page);
    }
    return schedules
        .findForSpecialties(
            doctorId,
            clinicId,
            product.specialtyIds(),
            first,
            last,
            product.durationMinutes(),
            page)
        .map(
            item ->
                new Availability(
                    item.schedule(),
                    item.windows(),
                    item.full(),
                    product.version(),
                    terms.agreedPrice()));
  }
}

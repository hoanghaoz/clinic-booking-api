package com.se100.clinic.company;

import com.se100.clinic.appointment.AppointmentBookingService;
import com.se100.clinic.appointment.BookingDtos.CorporateAppointment;
import com.se100.clinic.appointment.BookingDtos.Ticket;
import com.se100.clinic.auth.AuthenticatedUserService;
import com.se100.clinic.auth.enums.UserRole;
import com.se100.clinic.catalog.CatalogBookingService;
import com.se100.clinic.company.CompanyDtos.Actor;
import com.se100.clinic.company.CompanyDtos.BookingTerms;
import com.se100.clinic.company.CompanyDtos.CompanyRequest;
import com.se100.clinic.company.CompanyDtos.CompanyResponse;
import com.se100.clinic.company.CompanyDtos.ContractRequest;
import com.se100.clinic.company.CompanyDtos.ContractResponse;
import com.se100.clinic.company.CompanyDtos.EmployeeRow;
import com.se100.clinic.company.CompanyDtos.ImportRequest;
import com.se100.clinic.company.CompanyDtos.ImportResponse;
import com.se100.clinic.company.CompanyDtos.MemberResponse;
import com.se100.clinic.company.CompanyDtos.PackageRequest;
import com.se100.clinic.company.CompanyDtos.PackageResponse;
import com.se100.clinic.company.CompanyDtos.RepresentativeRequest;
import com.se100.clinic.company.CompanyDtos.RepresentativeResponse;
import com.se100.clinic.company.CompanyDtos.ScheduleRequest;
import com.se100.clinic.company.enums.CompanyStatus;
import com.se100.clinic.company.enums.ContractMemberStatus;
import com.se100.clinic.company.enums.CorporateContractStatus;
import com.se100.clinic.patient.PatientService;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.CommonErrorCode;
import com.se100.clinic.shared.error.ConflictException;
import com.se100.clinic.shared.error.DbErrors;
import com.se100.clinic.shared.error.FieldViolation;
import com.se100.clinic.shared.error.NotFoundException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

@Service
@Validated
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CompanyService {
  public static final Set<String> COMPANY_SORT = Set.of("code", "name", "createdAt");
  public static final Set<String> CONTRACT_SORT = Set.of("code", "startsOn", "endsOn", "createdAt");
  public static final Set<String> MEMBER_SORT = Set.of("employeeCode", "createdAt");
  private final CompanyRepository companies;
  private final CompanyUserRepository companyUsers;
  private final CorporateContractRepository contracts;
  private final ContractPackageRepository packages;
  private final ContractMemberRepository members;
  private final AuthenticatedUserService users;
  private final CatalogBookingService catalog;
  private final PatientService patients;
  private final AppointmentBookingService booking;
  private final CompanyBookingPolicyService policy;
  private final EntityManager em;
  private final Clock clock;

  public Actor actor(String principal) {
    Long id =
        users
            .userIdForPrincipal(principal)
            .orElseThrow(
                () -> new BusinessException(CommonErrorCode.AUTH_REQUIRED, "Cần đăng nhập"));
    return new Actor(id, users.roleForUserId(id).orElseThrow(CompanyService::forbidden));
  }

  public Page<CompanyResponse> list(
      String keyword, CompanyStatus status, Actor actor, Pageable page) {
    requireReader(actor);
    return companies
        .findAll(
            (root, query, cb) -> {
              var predicates = new ArrayList<jakarta.persistence.criteria.Predicate>();
              if (actor.role() == UserRole.COMPANY) {
                var sq = query.subquery(Long.class);
                var link = sq.from(CompanyUser.class);
                sq.select(link.get("id").get("companyId"))
                    .where(
                        cb.equal(link.get("id").get("userId"), actor.userId()),
                        cb.isTrue(link.get("active")));
                predicates.add(root.get("id").in(sq));
              }
              if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
              }
              if (keyword != null && !keyword.isBlank()) {
                String pattern = containing(keyword);
                predicates.add(
                    cb.or(
                        cb.like(cb.lower(root.get("name")), pattern, '\\'),
                        cb.like(cb.lower(root.get("code")), pattern, '\\')));
              }
              return cb.and(predicates.toArray(jakarta.persistence.criteria.Predicate[]::new));
            },
            page)
        .map(CompanyResponse::from);
  }

  public CompanyResponse get(UUID companyId, Actor actor) {
    return CompanyResponse.from(company(companyId, actor));
  }

  @Transactional
  public CompanyResponse create(@NotNull @Valid CompanyRequest request, Actor actor) {
    requireAdmin(actor);
    Company company = new Company();
    apply(company, request);
    return saveCompany(company);
  }

  @Transactional
  public CompanyResponse update(UUID id, @NotNull @Valid CompanyRequest request, Actor actor) {
    requireAdmin(actor);
    Company company = company(id, actor);
    em.refresh(company, LockModeType.PESSIMISTIC_WRITE);
    apply(company, request);
    CompanyResponse response = saveCompany(company);
    em.flush();
    List<Long> ids =
        em.createQuery(
                "select distinct m.patientId from ContractMember m "
                    + "where m.contractPackage.contract.company = :company order by m.patientId",
                Long.class)
            .setParameter("company", company)
            .getResultList();
    ids.forEach(policy::refreshPatientClass);
    return response;
  }

  @Transactional
  public RepresentativeResponse representative(
      UUID id, @NotNull @Valid RepresentativeRequest request, Actor actor) {
    requireAdmin(actor);
    Company company = company(id, actor);
    em.refresh(company, LockModeType.PESSIMISTIC_WRITE);
    Long user =
        users
            .userIdForPrincipal(request.principal().trim())
            .orElseThrow(
                () ->
                    new NotFoundException(
                        CommonErrorCode.NOT_FOUND, "Không tìm thấy tài khoản đang hoạt động"));
    if (users.roleForUserId(user).orElse(null) != UserRole.COMPANY) {
      throw forbidden();
    }
    CompanyUserId key = new CompanyUserId(company.getId(), user);
    CompanyUser link =
        companyUsers
            .findById(key)
            .orElseGet(
                () -> {
                  CompanyUser created = new CompanyUser();
                  created.setId(key);
                  created.setCompany(company);
                  return created;
                });
    link.setActive(request.active());
    companyUsers.saveAndFlush(link);
    return new RepresentativeResponse(request.principal().trim(), link.isActive());
  }

  public Page<ContractResponse> contracts(UUID companyId, Actor actor, Pageable page) {
    return contracts.findByCompany(company(companyId, actor), page).map(ContractResponse::from);
  }

  public ContractResponse contract(UUID companyId, UUID contractId, Actor actor) {
    return ContractResponse.from(contractEntity(companyId, contractId, actor, false));
  }

  @Transactional
  public ContractResponse createContract(
      UUID companyId, @NotNull @Valid ContractRequest request, Actor actor) {
    requireAdmin(actor);
    Company company = company(companyId, actor);
    CorporateContract contract = new CorporateContract();
    contract.setCompany(company);
    contract.setCreatedByUserId(actor.userId());
    apply(contract, request);
    return saveContract(contract);
  }

  @Transactional
  public ContractResponse updateContract(
      UUID companyId, UUID contractId, @NotNull @Valid ContractRequest request, Actor actor) {
    requireAdmin(actor);
    CorporateContract contract = contractEntity(companyId, contractId, actor, true);
    if (request.version() != null && !request.version().equals(contract.getVersion())) {
      throw new ConflictException(
          CompanyErrorCode.CORPORATE_CONTRACT_CHANGED,
          "Hợp đồng vừa được sửa ở nơi khác, tải lại rồi sửa tiếp");
    }
    // Contract terms are immutable after the first enrollment. Closing the contract is allowed.
    if (!members.findByContractPackageContract(contract).isEmpty()
        && (!contract.getStartsOn().equals(request.startsOn())
            || !contract.getEndsOn().equals(request.endsOn())
            || contract.getBookingPriority() != request.bookingPriority()
            || !contract.getCode().equals(request.code().trim())
            || (contract.getStatus() != CorporateContractStatus.ACTIVE
                && request.status() == CorporateContractStatus.ACTIVE))) {
      throw new ConflictException(
          CompanyErrorCode.CORPORATE_CONTRACT_LOCKED,
          "Hợp đồng đã ghi danh: không sửa thời hạn, mã, ưu tiên hoặc kích hoạt lại hợp đồng đã đóng");
    }
    apply(contract, request);
    ContractResponse response = saveContract(contract);
    em.flush();
    members.findByContractPackageContract(contract).stream()
        .map(ContractMember::getPatientId)
        .distinct()
        .sorted()
        .forEach(policy::refreshPatientClass);
    return response;
  }

  public Page<PackageResponse> packages(
      UUID companyId, UUID contractId, Actor actor, Pageable page) {
    return packages
        .findByContract(contractEntity(companyId, contractId, actor, false), page)
        .map(this::packageResponse);
  }

  public PackageResponse getPackage(UUID companyId, UUID contractId, Long packageId, Actor actor) {
    return packageResponse(item(companyId, contractId, packageId, actor, false));
  }

  @Transactional
  public PackageResponse updatePackage(
      UUID companyId,
      UUID contractId,
      Long packageId,
      @NotNull @Valid PackageRequest request,
      Actor actor) {
    requireAdmin(actor);
    ContractPackage item = item(companyId, contractId, packageId, actor, true);
    if (item.getContract().getStatus() != CorporateContractStatus.DRAFT
        || members.countByContractPackageAndStatus(item, ContractMemberStatus.ENROLLED) > 0) {
      throw new ConflictException(
          CompanyErrorCode.CORPORATE_CONTRACT_LOCKED,
          "Chỉ sửa gói khi hợp đồng nháp và chưa ghi danh");
    }
    if (request.depositRequired().compareTo(request.agreedPrice()) > 0) {
      throw invalid("depositRequired", "Tạm ứng không được vượt giá thỏa thuận");
    }
    var product =
        catalog.lockPackageForBooking(request.packagePublicId(), request.packageVersion());
    item.setPackageVersionId(product.packageVersionId());
    item.setAgreedPrice(request.agreedPrice());
    item.setDepositRequired(request.depositRequired());
    item.setMaxParticipants(request.maxParticipants());
    try {
      return packageResponse(packages.saveAndFlush(item));
    } catch (DataIntegrityViolationException e) {
      if (DbErrors.isUniqueViolation(e)) {
        throw new ConflictException(
            CompanyErrorCode.CONTRACT_PACKAGE_DUPLICATE, "Gói đã có trong hợp đồng");
      }
      throw e;
    }
  }

  @Transactional
  public PackageResponse addPackage(
      UUID companyId, UUID contractId, @NotNull @Valid PackageRequest request, Actor actor) {
    requireAdmin(actor);
    CorporateContract contract = contractEntity(companyId, contractId, actor, true);
    if (contract.getStatus() == CorporateContractStatus.CANCELLED
        || contract.getStatus() == CorporateContractStatus.COMPLETED) {
      throw new ConflictException(CompanyErrorCode.CORPORATE_CONTRACT_LOCKED, "Hợp đồng đã đóng");
    }
    if (request.depositRequired().compareTo(request.agreedPrice()) > 0) {
      throw invalid("depositRequired", "Tạm ứng không được vượt giá thỏa thuận");
    }
    var product =
        catalog.lockPackageForBooking(request.packagePublicId(), request.packageVersion());
    ContractPackage item = new ContractPackage();
    item.setContract(contract);
    item.setPackageVersionId(product.packageVersionId());
    item.setAgreedPrice(request.agreedPrice());
    item.setDepositRequired(request.depositRequired());
    item.setMaxParticipants(request.maxParticipants());
    try {
      return packageResponse(packages.saveAndFlush(item));
    } catch (DataIntegrityViolationException e) {
      if (DbErrors.isUniqueViolation(e)) {
        throw new ConflictException(
            CompanyErrorCode.CONTRACT_PACKAGE_DUPLICATE, "Gói đã có trong hợp đồng");
      }
      throw e;
    }
  }

  public Page<MemberResponse> members(
      UUID companyId,
      UUID contractId,
      Long packageId,
      String keyword,
      ContractMemberStatus status,
      Boolean scheduled,
      Actor actor,
      Pageable page) {
    ContractPackage item = item(companyId, contractId, packageId, actor, false);
    Page<ContractMember> found =
        members.search(
            item,
            containing(keyword),
            status == null ? List.of(ContractMemberStatus.values()) : List.of(status),
            scheduled,
            page);
    var appointments = booking.corporateAppointments(found.map(ContractMember::getId).getContent());
    return found.map(member -> memberResponse(member, appointments.get(member.getId())));
  }

  @Transactional
  public ImportResponse enroll(
      UUID companyId,
      UUID contractId,
      Long packageId,
      @NotNull @Valid ImportRequest request,
      Actor actor) {
    ContractPackage item = item(companyId, contractId, packageId, actor, true);
    requireActive(item.getContract());
    Set<String> codes = new HashSet<>();
    Set<String> identities = new HashSet<>();
    for (int i = 0; i < request.employees().size(); i++) {
      EmployeeRow row = request.employees().get(i);
      String identity = identityKey(row);
      if (!codes.add(row.employeeCode().trim()) || !identities.add(identity)) {
        throw invalid("employees[" + i + "]", "Nhân viên hoặc giấy tờ bị lặp trong file");
      }
    }
    int created = 0, unchanged = 0, updated = 0;
    List<String> keptOwnAccount = new ArrayList<>();
    Company company = item.getContract().getCompany();
    List<ContractMember> result = new ArrayList<>();
    // All requests acquire shared patient locks in the same order across contracts.
    List<EmployeeRow> ordered =
        request.employees().stream()
            .sorted(Comparator.comparing(CompanyService::identityKey))
            .toList();
    for (EmployeeRow row : ordered) {
      int inputIndex = request.employees().indexOf(row);
      PatientService.CorporatePatient patient;
      try {
        patient = patients.resolveCorporatePatient(row.patient());
      } catch (BusinessException e) {
        List<FieldViolation> violations =
            e.getViolations().isEmpty()
                ? List.of(
                    new FieldViolation("employees[" + inputIndex + "].patient", e.getMessage()))
                : e.getViolations().stream()
                    .map(
                        v ->
                            new FieldViolation(
                                "employees[" + inputIndex + "].patient." + v.field(), v.message()))
                    .toList();
        throw new BusinessException(
            CompanyErrorCode.CORPORATE_IMPORT_INVALID,
            "Danh sách có dòng không hợp lệ; chưa ghi dữ liệu",
            violations);
      }
      // Only a company that already listed this person maintains their contact details.
      if (members.existsByContractPackage_Contract_CompanyAndPatientId(company, patient.id())) {
        switch (patients.updateCorporateContact(patient.id(), row.patient())) {
          case UPDATED -> updated++;
          case OWN_ACCOUNT -> keptOwnAccount.add(row.employeeCode().trim());
          case UNCHANGED -> {}
        }
      }
      ContractMember byPatient =
          members.findByContractPackageAndPatientId(item, patient.id()).orElse(null);
      ContractMember byCode =
          members
              .findByContractPackageAndEmployeeCode(item, row.employeeCode().trim())
              .orElse(null);
      if ((byPatient != null && !byPatient.getEmployeeCode().equals(row.employeeCode().trim()))
          || (byCode != null && !byCode.getPatientId().equals(patient.id()))) {
        throw new ConflictException(
            CompanyErrorCode.CONTRACT_MEMBER_CONFLICT,
            "Dòng " + (inputIndex + 2) + ": mã nhân viên và hồ sơ không khớp đăng ký trước");
      }
      if (byPatient != null && byPatient.getStatus() == ContractMemberStatus.ENROLLED) {
        unchanged++;
        result.add(byPatient);
        continue;
      }
      long count = members.countByContractPackageAndStatus(item, ContractMemberStatus.ENROLLED);
      if (item.getMaxParticipants() != null && count >= item.getMaxParticipants()) {
        throw new ConflictException(
            CompanyErrorCode.CONTRACT_CAPACITY_EXCEEDED, "Danh sách vượt hạn mức gói hợp đồng");
      }
      ContractMember member = byPatient == null ? new ContractMember() : byPatient;
      member.setContractPackage(item);
      member.setPatientId(patient.id());
      member.setEmployeeCode(row.employeeCode().trim());
      member.setUploadedByUserId(actor.userId());
      member.setStatus(ContractMemberStatus.ENROLLED);
      members.saveAndFlush(member);
      policy.refreshPatientClass(patient.id());
      result.add(member);
      created++;
    }
    var appointments =
        booking.corporateAppointments(result.stream().map(ContractMember::getId).toList());
    return new ImportResponse(
        created,
        unchanged,
        updated,
        keptOwnAccount,
        result.stream()
            .map(member -> memberResponse(member, appointments.get(member.getId())))
            .toList());
  }

  @Transactional
  public MemberResponse cancelMember(
      UUID companyId, UUID contractId, Long packageId, Long memberId, Actor actor) {
    ContractPackage item = item(companyId, contractId, packageId, actor, true);
    ContractMember member = member(item, memberId);
    if (booking.hasCorporateAppointment(memberId)) {
      throw new ConflictException(
          CompanyErrorCode.CONTRACT_MEMBER_ALREADY_BOOKED,
          "Hủy lịch hẹn hiện tại trước khi hủy ghi danh");
    }
    member.setStatus(ContractMemberStatus.CANCELLED);
    em.flush();
    policy.refreshPatientClass(member.getPatientId());
    return memberResponse(member);
  }

  @Transactional
  public Ticket schedule(
      UUID companyId,
      UUID contractId,
      Long packageId,
      Long memberId,
      @NotNull @Valid ScheduleRequest request,
      Actor actor) {
    ContractPackage item = item(companyId, contractId, packageId, actor, true);
    member(item, memberId);
    return booking.bookCorporate(
        policy.requireVisit(memberId, request.startAt().atZone(clock.getZone()).toLocalDate()),
        request);
  }

  public void authorizePackage(UUID companyId, UUID contractId, Long packageId, Actor actor) {
    item(companyId, contractId, packageId, actor, false);
  }

  /** Internal read interface: first enforce the same nested ownership as scheduling. */
  public BookingTerms bookingTerms(
      UUID companyId, UUID contractId, Long packageId, Long memberId, Actor actor) {
    ContractPackage item = item(companyId, contractId, packageId, actor, false);
    member(item, memberId);
    return policy.requireVisit(memberId, LocalDate.now(clock));
  }

  private Company company(UUID publicId, Actor actor) {
    requireReader(actor);
    Company company =
        companies
            .findByPublicId(publicId)
            .orElseThrow(
                () ->
                    new NotFoundException(
                        CompanyErrorCode.COMPANY_NOT_FOUND, "Không tìm thấy doanh nghiệp"));
    if (actor.role() == UserRole.COMPANY
        && !companyUsers.existsByIdCompanyIdAndIdUserIdAndActiveTrue(
            company.getId(), actor.userId())) {
      throw forbidden();
    }
    return company;
  }

  private CorporateContract contractEntity(
      UUID companyId, UUID contractId, Actor actor, boolean lock) {
    Company company = company(companyId, actor);
    if (lock) {
      em.refresh(company, LockModeType.PESSIMISTIC_WRITE);
      if (actor.role() == UserRole.COMPANY
          && !companyUsers.existsByIdCompanyIdAndIdUserIdAndActiveTrue(
              company.getId(), actor.userId())) {
        throw forbidden();
      }
    }
    CorporateContract contract =
        (lock ? contracts.lockByPublicId(contractId) : contracts.findByPublicId(contractId))
            .orElseThrow(
                () ->
                    new NotFoundException(
                        CompanyErrorCode.CORPORATE_CONTRACT_NOT_FOUND, "Không tìm thấy hợp đồng"));
    if (!contract.getCompany().getId().equals(company.getId())) {
      throw forbidden();
    }
    return contract;
  }

  private ContractPackage item(
      UUID companyId, UUID contractId, Long packageId, Actor actor, boolean lock) {
    CorporateContract contract = contractEntity(companyId, contractId, actor, lock);
    return packages
        .findByIdAndContract(packageId, contract)
        .orElseThrow(
            () ->
                new NotFoundException(
                    CompanyErrorCode.CONTRACT_PACKAGE_NOT_FOUND, "Không tìm thấy gói hợp đồng"));
  }

  private ContractMember member(ContractPackage item, Long memberId) {
    return members
        .findByIdAndContractPackage(memberId, item)
        .orElseThrow(
            () ->
                new NotFoundException(
                    CompanyErrorCode.CONTRACT_MEMBER_NOT_FOUND,
                    "Không tìm thấy nhân viên trong gói hợp đồng"));
  }

  private void requireActive(CorporateContract contract) {
    LocalDate today = LocalDate.now(clock);
    if (contract.getStatus() != CorporateContractStatus.ACTIVE
        || contract.getCompany().getStatus() != CompanyStatus.ACTIVE
        || today.isBefore(contract.getStartsOn())
        || today.isAfter(contract.getEndsOn())) {
      throw new ConflictException(
          CompanyErrorCode.CORPORATE_CONTRACT_INACTIVE,
          "Doanh nghiệp hoặc hợp đồng chưa/không còn hiệu lực");
    }
  }

  private MemberResponse memberResponse(ContractMember member) {
    return memberResponse(
        member, booking.corporateAppointments(List.of(member.getId())).get(member.getId()));
  }

  private MemberResponse memberResponse(ContractMember member, CorporateAppointment appointment) {
    var patient = patients.corporatePatient(member.getPatientId());
    return new MemberResponse(
        member.getId(),
        member.getEmployeeCode(),
        patient.publicId(),
        patient.fullName(),
        patient.patientClass(),
        member.getStatus(),
        appointment);
  }

  private PackageResponse packageResponse(ContractPackage item) {
    var ref = catalog.contractPackageReference(item.getPackageVersionId());
    return new PackageResponse(
        item.getId(),
        ref.packagePublicId(),
        ref.version(),
        item.getAgreedPrice(),
        item.getDepositRequired(),
        item.getMaxParticipants(),
        members.countByContractPackageAndStatus(item, ContractMemberStatus.ENROLLED));
  }

  private static void apply(Company c, CompanyRequest r) {
    c.setCode(r.code().trim());
    c.setName(r.name().trim());
    c.setTaxCode(r.taxCode().trim());
    c.setAddress(r.address().trim());
    c.setContactName(clean(r.contactName()));
    c.setContactEmail(clean(r.contactEmail()));
    c.setContactPhone(clean(r.contactPhone()));
    c.setStatus(r.status());
  }

  private static void apply(CorporateContract c, ContractRequest r) {
    if (r.endsOn().isBefore(r.startsOn())) {
      throw invalid("endsOn", "Ngày kết thúc phải từ ngày bắt đầu trở đi");
    }
    c.setCode(r.code().trim());
    c.setStartsOn(r.startsOn());
    c.setEndsOn(r.endsOn());
    c.setBookingPriority(r.bookingPriority());
    c.setPaymentTerms(clean(r.paymentTerms()));
    c.setNote(clean(r.note()));
    c.setStatus(r.status());
  }

  private CompanyResponse saveCompany(Company company) {
    try {
      return CompanyResponse.from(companies.saveAndFlush(company));
    } catch (DataIntegrityViolationException e) {
      if (DbErrors.isUniqueViolation(e)) {
        throw new ConflictException(
            CompanyErrorCode.COMPANY_DUPLICATE, "Mã doanh nghiệp hoặc mã số thuế đã tồn tại");
      }
      throw e;
    }
  }

  private ContractResponse saveContract(CorporateContract contract) {
    try {
      return ContractResponse.from(contracts.saveAndFlush(contract));
    } catch (DataIntegrityViolationException e) {
      if (DbErrors.isUniqueViolation(e)) {
        throw new ConflictException(
            CompanyErrorCode.CORPORATE_CONTRACT_DUPLICATE, "Mã hợp đồng đã tồn tại");
      }
      throw e;
    }
  }

  private static String identityKey(EmployeeRow row) {
    var p = row.patient();
    return p.identityType()
        + "|"
        + p.identityIssuer().trim()
        + "|"
        + p.identityNumber().replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
  }

  /** LIKE pattern for "contains", with the user's own wildcards escaped by a backslash. */
  private static String containing(String keyword) {
    if (keyword == null || keyword.isBlank()) {
      return "%";
    }
    String escaped =
        keyword
            .trim()
            .toLowerCase(Locale.ROOT)
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_");
    return "%" + escaped + "%";
  }

  private static String clean(String text) {
    return text == null || text.isBlank() ? null : text.trim();
  }

  private static void requireReader(Actor actor) {
    if (actor == null || (actor.role() != UserRole.ADMIN && actor.role() != UserRole.COMPANY)) {
      throw forbidden();
    }
  }

  private static void requireAdmin(Actor actor) {
    if (actor == null || actor.role() != UserRole.ADMIN) {
      throw forbidden();
    }
  }

  private static BusinessException forbidden() {
    return new BusinessException(CommonErrorCode.FORBIDDEN, "Không có quyền truy cập doanh nghiệp");
  }

  static BusinessException invalid(String field, String message) {
    return new BusinessException(
        CommonErrorCode.VALIDATION_ERROR,
        "Dữ liệu không hợp lệ",
        List.of(new FieldViolation(field, message)));
  }
}

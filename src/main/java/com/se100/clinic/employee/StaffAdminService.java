package com.se100.clinic.employee;

import com.se100.clinic.auth.AuthDtos.AccountSummary;
import com.se100.clinic.auth.AuthenticatedUserService;
import com.se100.clinic.auth.enums.UserRole;
import com.se100.clinic.employee.StaffDtos.CreateStaffRequest;
import com.se100.clinic.employee.StaffDtos.StaffClinic;
import com.se100.clinic.employee.StaffDtos.StaffView;
import com.se100.clinic.employee.StaffDtos.UpdateStaffRequest;
import com.se100.clinic.employee.enums.EmployeeStatus;
import com.se100.clinic.facility.FacilitySchedulingService;
import com.se100.clinic.facility.FacilitySchedulingService.BookingClinic;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.ConflictException;
import com.se100.clinic.shared.error.DbErrors;
import com.se100.clinic.shared.error.NotFoundException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Medical staff profiles and the clinics they work at, as an admin manages them. */
@Service
@RequiredArgsConstructor
class StaffAdminService {

  private final StaffRepository staffs;
  private final ClinicStaffRepository assignments;
  private final AuthenticatedUserService users;
  private final FacilitySchedulingService facilities;

  @Transactional(readOnly = true)
  Page<StaffView> list(
      String keyword, EmployeeStatus status, UUID clinicPublicId, Pageable pageable) {
    Long clinic =
        clinicPublicId == null ? null : clinicIds(Set.of(clinicPublicId)).iterator().next();
    Page<Staff> page = staffs.search(pattern(keyword), status, clinic, pageable);
    Map<UUID, StaffView> views =
        views(page.getContent()).stream()
            .collect(Collectors.toMap(StaffView::publicId, Function.identity()));
    return page.map(staff -> views.get(staff.getPublicId()));
  }

  @Transactional(readOnly = true)
  StaffView view(UUID publicId) {
    return views(List.of(find(publicId))).getFirst();
  }

  /** Active medical staff accounts that have no profile yet. */
  @Transactional(readOnly = true)
  Page<AccountSummary> availableAccounts(String keyword, Pageable pageable) {
    return users.activeAccounts(
        UserRole.MEDICAL_STAFF, keyword, staffs.findLinkedUserIds(), pageable);
  }

  @Transactional
  StaffView create(CreateStaffRequest request) {
    UserRole role =
        users
            .roleForUserId(request.userId())
            .orElseThrow(
                () ->
                    new NotFoundException(
                        EmployeeErrorCode.STAFF_ACCOUNT_NOT_FOUND, "Không tìm thấy tài khoản"));
    if (role != UserRole.MEDICAL_STAFF) {
      throw new BusinessException(
          EmployeeErrorCode.ACCOUNT_NOT_MEDICAL_STAFF,
          "Tài khoản không có vai trò nhân viên y tế (MEDICAL_STAFF)");
    }
    if (staffs.existsByUserId(request.userId())) {
      throw alreadyExists();
    }
    Set<Long> clinics = clinicIds(request.clinicPublicIds());

    Staff staff = new Staff();
    staff.setUserId(request.userId());
    staff.setName(request.name().strip());
    staff.setStatus(EmployeeStatus.WORKING);
    try {
      staffs.saveAndFlush(staff);
    } catch (DataIntegrityViolationException e) {
      if (DbErrors.isUniqueViolation(e)) {
        throw alreadyExists();
      }
      throw e;
    }
    assign(staff, clinics);
    return views(List.of(staff)).getFirst();
  }

  @Transactional
  StaffView update(UUID publicId, UpdateStaffRequest request) {
    Staff staff = find(publicId);
    Set<Long> clinics = clinicIds(request.clinicPublicIds());
    staff.setName(request.name().strip());
    staff.setStatus(request.status());
    assign(staff, clinics);
    return views(List.of(staff)).getFirst();
  }

  /** Makes these the clinics of the staff member, leaving the ones they already have alone. */
  private void assign(Staff staff, Set<Long> wanted) {
    List<ClinicStaff> current = assignments.findByIdStaffIdIn(List.of(staff.getId()));
    assignments.deleteAll(
        current.stream().filter(a -> !wanted.contains(a.getId().getClinicId())).toList());
    Set<Long> kept = current.stream().map(a -> a.getId().getClinicId()).collect(Collectors.toSet());
    for (Long clinicId : wanted) {
      if (!kept.contains(clinicId)) {
        ClinicStaff assignment = new ClinicStaff();
        assignment.setId(new ClinicStaffId(staff.getId(), clinicId));
        assignment.setStaff(staff);
        assignments.save(assignment);
      }
    }
    assignments.flush();
  }

  private Set<Long> clinicIds(Set<UUID> publicIds) {
    List<BookingClinic> found = facilities.clinicsByPublicIds(publicIds);
    if (found.size() != publicIds.size()) {
      throw new NotFoundException(EmployeeErrorCode.STAFF_CLINIC_NOT_FOUND, "Không tìm thấy cơ sở");
    }
    return found.stream().map(BookingClinic::id).collect(Collectors.toSet());
  }

  private List<StaffView> views(List<Staff> page) {
    Map<Long, AccountSummary> accounts =
        users.accounts(page.stream().map(Staff::getUserId).toList()).stream()
            .collect(Collectors.toMap(AccountSummary::userId, Function.identity()));
    List<ClinicStaff> assigned =
        assignments.findByIdStaffIdIn(page.stream().map(Staff::getId).toList());
    List<BookingClinic> clinics =
        facilities.clinicsByIds(
            assigned.stream().map(a -> a.getId().getClinicId()).collect(Collectors.toSet()));
    return page.stream()
        .map(
            staff -> {
              Set<Long> ids =
                  assigned.stream()
                      .filter(a -> a.getId().getStaffId().equals(staff.getId()))
                      .map(a -> a.getId().getClinicId())
                      .collect(Collectors.toSet());
              return new StaffView(
                  staff.getPublicId(),
                  staff.getName(),
                  staff.getStatus(),
                  accounts.get(staff.getUserId()),
                  clinics.stream()
                      .filter(c -> ids.contains(c.id()))
                      .map(c -> new StaffClinic(c.publicId(), c.name()))
                      .toList());
            })
        .toList();
  }

  private Staff find(UUID publicId) {
    return staffs
        .findByPublicId(publicId)
        .orElseThrow(
            () ->
                new NotFoundException(
                    EmployeeErrorCode.STAFF_NOT_FOUND, "Không tìm thấy nhân viên"));
  }

  private static String pattern(String keyword) {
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

  private static ConflictException alreadyExists() {
    return new ConflictException(
        EmployeeErrorCode.STAFF_ALREADY_EXISTS, "Tài khoản này đã có hồ sơ nhân viên");
  }
}

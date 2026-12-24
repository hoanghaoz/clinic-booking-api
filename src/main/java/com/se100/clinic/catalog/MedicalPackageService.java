package com.se100.clinic.catalog;

import static com.se100.clinic.catalog.CatalogDtos.*;

import com.se100.clinic.catalog.enums.TargetGender;
import com.se100.clinic.shared.error.*;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class MedicalPackageService {
  // Sort fields use the response names; the list is built from current versions, so they are
  // mapped onto PackageVersion properties in toEntitySort.
  public static final Set<String> SORTABLE_FIELDS =
      Set.of("code", "name", "status", "price", "createdAt");
  public static final Sort DEFAULT_SORT = Sort.by("name");

  public static final Set<String> VERSION_SORTABLE_FIELDS = Set.of("effectiveFrom", "createdAt");
  public static final Sort VERSION_DEFAULT_SORT = Sort.by(Sort.Order.desc("effectiveFrom"));

  // Every field null = keep the current values; used to roll a version when only items change.
  private static final MedicalPackageUpdateDto NO_CHANGES =
      new MedicalPackageUpdateDto(
          null, null, null, null, null, null, null, null, null, null, null, null);

  private static final String FIRST_VERSION = "v1.0";
  private static final int MAX_MINOR_VERSION = 10;
  private final MedicalPackageRepository medicalPackageRepository;
  private final PackageVersionRepository packageVersionRepository;
  private final MedicalItemRepository medicalItemRepository;
  private final PackageVersionItemRepository packageVersionItemRepository;
  private final PackageSpecialityRepository packageSpecialityRepository;
  private final CatalogBookingService catalogBookingService;

  private static PackageVersion createNewPackageVersion(
      PackageVersionFields dto, PackageVersion base, MedicalPackage medicalPackage) {
    PackageVersion version = new PackageVersion();
    version.setMedicalPackage(medicalPackage);
    version.setCode(medicalPackage.getCode());
    version.setVersion(nextVersion(base.getVersion()));
    version.setName(coalesce(dto.name(), base.getName()));
    version.setDescription(coalesce(dto.description(), base.getDescription()));
    version.setTarget(coalesce(dto.gender(), base.getTarget()));
    version.setMinAge(coalesce(dto.minAge(), base.getMinAge()));
    version.setMaxAge(coalesce(dto.maxAge(), base.getMaxAge()));
    version.setInstruction(coalesce(dto.instruction(), base.getInstruction()));
    version.setStatus(coalesce(dto.status(), base.getStatus()));
    version.setUnitPrice(coalesce(dto.price(), base.getUnitPrice()));
    version.setPackageClass(coalesce(dto.packageClass(), base.getPackageClass()));
    version.setConsultationMinutes(
        coalesce(dto.consultationMinutes(), base.getConsultationMinutes()));
    // Postgres keeps microseconds: truncate so the response equals what a later read returns.
    version.setEffectiveFrom(
        coalesce(dto.effectiveFrom(), Instant.now().truncatedTo(ChronoUnit.MICROS)));
    return version;
  }

  private static void clearFields(PackageVersion version, MedicalPackageUpdateDto dto) {
    if (dto.clears(ClearableField.DESCRIPTION)) {
      version.setDescription(null);
    }
    if (dto.clears(ClearableField.MIN_AGE)) {
      version.setMinAge(null);
    }
    if (dto.clears(ClearableField.MAX_AGE)) {
      version.setMaxAge(null);
    }
    if (dto.clears(ClearableField.INSTRUCTION)) {
      version.setInstruction(null);
    }
  }

  /** Checked on the merged version, so an update that sets only one bound is covered too. */
  private static void validateAgeRange(PackageVersion version) {
    if (version.getMinAge() != null
        && version.getMaxAge() != null
        && version.getMinAge() > version.getMaxAge()) {
      throw new BusinessException(
          CommonErrorCode.VALIDATION_ERROR,
          "Dữ liệu gửi lên không hợp lệ",
          List.of(new FieldViolation("minAge", "minAge phải nhỏ hơn hoặc bằng maxAge")));
    }
  }

  /** Renames the API sort field {@code price} to the entity property {@code unitPrice}. */
  private static Pageable toEntitySort(Pageable pageable) {
    Sort sort =
        Sort.by(
            pageable.getSort().stream()
                .map(
                    order ->
                        "price".equals(order.getProperty())
                            ? order.withProperty("unitPrice")
                            : order)
                .toList());
    return PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), sort);
  }

  private static <T> T coalesce(T value, T fallback) {
    return value != null ? value : fallback;
  }

  /** Validate search request. */
  private static void validateSearchRequest(MedicalPackageSearchRequestDto request) {
    List<FieldViolation> violations = new ArrayList<>();
    if (request.minAge() != null
        && request.maxAge() != null
        && request.minAge() > request.maxAge()) {
      violations.add(new FieldViolation("minAge", "minAge phải nhỏ hơn hoặc bằng maxAge"));
    }
    if (request.minPrice() != null
        && request.maxPrice() != null
        && request.minPrice().compareTo(request.maxPrice()) > 0) {
      violations.add(new FieldViolation("minPrice", "minPrice phải nhỏ hơn hoặc bằng maxPrice"));
    }
    if (!violations.isEmpty()) {
      throw new BusinessException(
          CommonErrorCode.VALIDATION_ERROR, "Tham số tìm kiếm không hợp lệ", violations);
    }
  }

  /**
   * Builds the WHERE clause of the list query from whichever filters were supplied. Only the
   * current version of each package is matched, so every package appears exactly once.
   */
  private static Specification<PackageVersion> matching(
      MedicalPackageSearchRequestDto request, boolean inDescription) {
    return (root, query, cb) -> {
      List<Predicate> predicates = new ArrayList<>();
      predicates.add(cb.isNull(root.get("effectiveTo")));
      if (request.keyword() != null && !request.keyword().isBlank()) {
        String pattern = "%" + escapeLike(request.keyword().trim().toLowerCase(Locale.ROOT)) + "%";
        List<String> searched =
            inDescription ? List.of("name", "code", "description") : List.of("name", "code");
        predicates.add(
            cb.or(
                searched.stream()
                    .map(field -> cb.like(cb.lower(root.get(field)), pattern, '\\'))
                    .toArray(Predicate[]::new)));
      }
      if (request.status() != null) {
        predicates.add(cb.equal(root.get("status"), request.status()));
      }
      if (request.minPrice() != null) {
        predicates.add(cb.greaterThanOrEqualTo(root.get("unitPrice"), request.minPrice()));
      }
      if (request.maxPrice() != null) {
        predicates.add(cb.lessThanOrEqualTo(root.get("unitPrice"), request.maxPrice()));
      }

      if (request.gender() != null) {
        predicates.add(
            request.gender() == TargetGender.BOTH
                ? cb.equal(root.get("target"), TargetGender.BOTH)
                : root.get("target").in(request.gender(), TargetGender.BOTH));
      }
      if (request.packageClass() != null) {
        predicates.add(cb.equal(root.get("packageClass"), request.packageClass()));
      }

      if (request.minAge() != null) {
        predicates.add(
            cb.or(
                cb.isNull(root.get("maxAge")),
                cb.greaterThanOrEqualTo(root.get("maxAge"), request.minAge())));
      }

      if (request.maxAge() != null) {
        predicates.add(
            cb.or(
                cb.isNull(root.get("minAge")),
                cb.lessThanOrEqualTo(root.get("minAge"), request.maxAge())));
      }
      if (request.specialtyIds() != null && !request.specialtyIds().isEmpty()) {
        // A subquery rather than a join: a package matching two ids must still appear once.
        Subquery<Long> linked = query.subquery(Long.class);
        Root<PackageSpeciality> link = linked.from(PackageSpeciality.class);
        linked
            .select(link.get("id").get("packageId"))
            .where(link.get("id").get("specialtyId").in(request.specialtyIds()));
        predicates.add(root.get("medicalPackage").get("id").in(linked));
      }
      return cb.and(predicates.toArray(Predicate[]::new));
    };
  }

  /** Make user input literal in a LIKE pattern: {@code %} and {@code _} are wildcards otherwise. */
  private static String escapeLike(String raw) {
    return raw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
  }

  /** Specialty ids of each package, ascending, read with one query for the whole page. */
  private Map<Long, List<Long>> specialtyIdsByPackage(Collection<MedicalPackage> packages) {
    if (packages.isEmpty()) {
      return Map.of();
    }
    return packageSpecialityRepository.findAllByMedicalPackageIn(packages).stream()
        .map(PackageSpeciality::getId)
        .sorted(Comparator.comparing(PackageSpecialityId::getSpecialtyId))
        .collect(
            Collectors.groupingBy(
                PackageSpecialityId::getPackageId,
                Collectors.mapping(PackageSpecialityId::getSpecialtyId, Collectors.toList())));
  }

  /** Items of each version, keyed by version id, read with one query for the whole page. */
  private Map<Long, List<PackageVersionItem>> itemsByVersion(List<PackageVersion> versions) {
    if (versions.isEmpty()) {
      return Map.of();
    }
    return packageVersionItemRepository.findAllByPackageVersionIn(versions).stream()
        .collect(Collectors.groupingBy(row -> row.getPackageVersion().getId()));
  }

  /** {@code null} -> v1.0; v1.0 -> v1.1; ... v1.10 -> v2.0. */
  static String nextVersion(String lastVersion) {
    if (lastVersion == null) {
      return FIRST_VERSION;
    }
    int dot = lastVersion.lastIndexOf('.');
    int major = Integer.parseInt(lastVersion.substring(1, dot));
    int minor = Integer.parseInt(lastVersion.substring(dot + 1)) + 1;
    if (minor > MAX_MINOR_VERSION) {
      return "v" + (major + 1) + ".0";
    }
    return "v" + major + "." + minor;
  }

  /**
   * @param pageable already validated by {@code PageParams#toPageable}
   */
  @Transactional(readOnly = true)
  public Page<MedicalPackageResponseDto> list(
      MedicalPackageSearchRequestDto request, Pageable pageable) {
    return page(request, pageable, false);
  }

  /**
   * Like {@link #list}, but the keyword also matches the description.
   *
   * @param pageable sorted by names in {@link #SORTABLE_FIELDS} or by {@code id}
   */
  @Transactional(readOnly = true)
  public Page<MedicalPackageResponseDto> search(
      MedicalPackageSearchRequestDto request, Pageable pageable) {
    return page(request, pageable, true);
  }

  private Page<MedicalPackageResponseDto> page(
      MedicalPackageSearchRequestDto request, Pageable pageable, boolean inDescription) {
    validateSearchRequest(request);
    Page<PackageVersion> versions =
        packageVersionRepository.findAll(matching(request, inDescription), toEntitySort(pageable));
    Map<Long, List<Long>> specialtyIds =
        specialtyIdsByPackage(
            versions.getContent().stream().map(PackageVersion::getMedicalPackage).toList());
    Map<Long, List<PackageVersionItem>> items = itemsByVersion(versions.getContent());
    return versions.map(
        version ->
            MedicalPackageResponseDto.from(
                version.getMedicalPackage(),
                version,
                specialtyIds.getOrDefault(version.getMedicalPackage().getId(), List.of()),
                items.getOrDefault(version.getId(), List.of())));
  }

  /** The package with its current version and that version's items. */
  @Transactional(readOnly = true)
  public MedicalPackageDetailResponseDto getMedicalPackage(UUID packagePublicId) {
    MedicalPackage medicalPackage = findPackage(packagePublicId);
    PackageVersion currentVersion = findCurrentVersion(medicalPackage);
    return MedicalPackageDetailResponseDto.from(
        medicalPackage, currentVersion, versionItems(currentVersion));
  }

  /**
   * @param pageable already validated by {@code PageParams#toPageable}
   */
  @Transactional(readOnly = true)
  public Page<PackageVersionResponseDto> listVersions(UUID packagePublicId, Pageable pageable) {
    MedicalPackage medicalPackage = findPackage(packagePublicId);
    return packageVersionRepository
        .findAllByMedicalPackage(medicalPackage, pageable)
        .map(PackageVersionResponseDto::from);
  }

  @Transactional(readOnly = true)
  public PackageVersionDetailResponseDto getVersion(UUID packagePublicId, String version) {
    MedicalPackage medicalPackage = findPackage(packagePublicId);
    PackageVersion packageVersion =
        packageVersionRepository
            .findByMedicalPackageAndVersion(medicalPackage, version)
            .orElseThrow(
                () ->
                    new NotFoundException(
                        CatalogErrorCode.MEDICAL_PACKAGE_VERSION_NOT_FOUND,
                        "Không tìm thấy phiên bản '" + version + "' của gói khám"));
    return PackageVersionDetailResponseDto.from(packageVersion, versionItems(packageVersion));
  }

  private MedicalPackage findPackage(UUID packagePublicId) {
    return medicalPackageRepository
        .findByPublicId(packagePublicId)
        .orElseThrow(MedicalPackageService::packageNotFound);
  }

  /**
   * For writers that roll a new version: takes the package row lock, and must run before the
   * current version is read, so a writer that had to wait sees the version the other one created.
   */
  private MedicalPackage findPackageForUpdate(UUID packagePublicId) {
    return medicalPackageRepository
        .findByPublicIdForUpdate(packagePublicId)
        .orElseThrow(MedicalPackageService::packageNotFound);
  }

  private static NotFoundException packageNotFound() {
    return new NotFoundException(
        CatalogErrorCode.MEDICAL_PACKAGE_NOT_FOUND, "Không tìm thấy gói khám");
  }

  private PackageVersion findCurrentVersion(MedicalPackage medicalPackage) {
    return packageVersionRepository
        .findFirstByMedicalPackageOrderByEffectiveFromDesc(medicalPackage)
        .orElseThrow(
            () ->
                new NotFoundException(
                    CatalogErrorCode.MEDICAL_PACKAGE_VERSION_NOT_FOUND,
                    "Không tìm thấy phiên bản của gói khám"));
  }

  private List<PackageVersionItem> versionItems(PackageVersion packageVersion) {
    return packageVersionItemRepository.findAllByPackageVersionIdOrderByPositionAsc(
        packageVersion.getId());
  }

  /**
   * Item changes never edit a version: each one rolls the package to a new version whose rows are
   * copies of the current ones (old snapshots kept) plus the change.
   */
  @Transactional
  public PackageVersionDetailResponseDto addPackageItem(
      UUID packagePublicId, MedicalPackageItemAddDto request) {
    MedicalPackage medicalPackage = findPackageForUpdate(packagePublicId);
    PackageVersion current = findCurrentVersion(medicalPackage);
    List<PackageVersionItem> rows = versionItems(current);
    if (findRow(rows, request.medicalItemPublicId()).isPresent()) {
      throw new ConflictException(
          CatalogErrorCode.MEDICAL_PACKAGE_ITEM_EXISTS, "Hạng mục đã có trong gói khám");
    }
    requirePositionFree(rows, request.position(), request.medicalItemPublicId());
    // Unknown (404) and inactive (409) items are rejected here, before any version is created.
    Map<UUID, MedicalItem> itemsById =
        loadMedicalItems(new MedicalPackageItemAddListDto(List.of(request)));

    PackageVersion next = startNextVersion(medicalPackage, current);
    List<PackageVersionItem> nextRows = new ArrayList<>(copyVersionItems(rows, next));
    nextRows.addAll(toVersionItems(next, List.of(request), itemsById));
    return saveVersionItems(next, nextRows);
  }

  /** A request that changes nothing returns the current version instead of rolling a new one. */
  @Transactional
  public PackageVersionDetailResponseDto updatePackageItem(
      UUID packagePublicId, UUID medicalItemPublicId, MedicalPackageItemUpdateDto request) {
    MedicalPackage medicalPackage = findPackageForUpdate(packagePublicId);
    PackageVersion current = findCurrentVersion(medicalPackage);
    List<PackageVersionItem> rows = versionItems(current);
    PackageVersionItem row = findRowOrThrow(rows, medicalItemPublicId);
    if (row.getQuantity().equals(request.quantity())
        && row.getPosition().equals(request.position())) {
      return PackageVersionDetailResponseDto.from(current, rows);
    }
    requirePositionFree(rows, request.position(), medicalItemPublicId);

    PackageVersion next = startNextVersion(medicalPackage, current);
    List<PackageVersionItem> nextRows = new ArrayList<>(copyVersionItems(rows, next));
    PackageVersionItem changed = findRowOrThrow(nextRows, medicalItemPublicId);
    changed.setQuantity(request.quantity());
    changed.setPosition(request.position());
    return saveVersionItems(next, nextRows);
  }

  @Transactional
  public PackageVersionDetailResponseDto removePackageItem(
      UUID packagePublicId, UUID medicalItemPublicId) {
    MedicalPackage medicalPackage = findPackageForUpdate(packagePublicId);
    PackageVersion current = findCurrentVersion(medicalPackage);
    List<PackageVersionItem> rows = versionItems(current);
    findRowOrThrow(rows, medicalItemPublicId);
    if (rows.size() == 1) {
      throw new ConflictException(
          CatalogErrorCode.MEDICAL_PACKAGE_ITEMS_REQUIRED, "Gói khám phải có ít nhất một hạng mục");
    }

    PackageVersion next = startNextVersion(medicalPackage, current);
    List<PackageVersionItem> remaining =
        rows.stream().filter(row -> !isItem(row, medicalItemPublicId)).toList();
    return saveVersionItems(next, new ArrayList<>(copyVersionItems(remaining, next)));
  }

  @Transactional
  public MedicalPackageResponseDto createMedicalPackage(MedicalPackageCreateDto dto) {
    if (medicalPackageRepository.findByCode(dto.code()).isPresent()) {
      throw new ConflictException(
          CatalogErrorCode.MEDICAL_PACKAGE_EXISTS, "Mã gói khám '" + dto.code() + "' đã tồn tại");
    }
    Map<UUID, MedicalItem> itemsById = loadMedicalItems(dto.medicalItems());

    MedicalPackage medicalPackage = new MedicalPackage();
    medicalPackage.setCode(dto.code());
    medicalPackage.setName(dto.name());
    medicalPackageRepository.save(medicalPackage);

    PackageVersion packageVersion =
        createNewPackageVersion(dto, new PackageVersion(), medicalPackage);
    validateAgeRange(packageVersion);
    packageVersionRepository.save(packageVersion);
    // Checks every specialty; an unknown or inactive one rolls the whole creation back.
    List<Long> specialtyIds =
        catalogBookingService.replacePackageSpecialties(
            medicalPackage.getPublicId(), dto.specialtyIds());

    List<PackageVersionItem> versionItems =
        toVersionItems(packageVersion, dto.medicalItems().items(), itemsById);
    packageVersionItemRepository.saveAll(versionItems);
    return MedicalPackageResponseDto.from(
        medicalPackage, packageVersion, specialtyIds, versionItems);
  }

  @Transactional
  public MedicalPackageResponseDto updateMedicalPackage(
      MedicalPackageUpdateDto dto, UUID packagePublicId) {
    MedicalPackage medicalPackage = findPackageForUpdate(packagePublicId);
    PackageVersion currentVersion = findCurrentVersion(medicalPackage);
    // Validate the new items before anything is changed.
    Map<UUID, MedicalItem> itemsById =
        dto.medicalItems() == null ? null : loadMedicalItems(dto.medicalItems());

    if (dto.name() != null) {
      medicalPackage.setName(dto.name());
    }
    PackageVersion newVersion = createNewPackageVersion(dto, currentVersion, medicalPackage);
    clearFields(newVersion, dto);
    validateAgeRange(newVersion);

    // old version ends exactly when the new one starts: no gap, no overlap
    currentVersion.setEffectiveTo(newVersion.getEffectiveFrom());
    packageVersionRepository.save(newVersion);

    // No items in the request: the new version keeps the old items. Otherwise they are replaced.
    List<PackageVersionItem> versionItems =
        itemsById == null
            ? copyVersionItems(currentVersion, newVersion)
            : toVersionItems(newVersion, dto.medicalItems().items(), itemsById);
    packageVersionItemRepository.saveAll(versionItems);

    return MedicalPackageResponseDto.from(
        medicalPackage,
        newVersion,
        specialtyIdsByPackage(List.of(medicalPackage))
            .getOrDefault(medicalPackage.getId(), List.of()),
        versionItems);
  }

  /**
   * Rejects repeated items or positions (400) and unknown items (404); returns the requested items
   * by public id. Set.add returning false pinpoints the repeated element.
   */
  private Map<UUID, MedicalItem> loadMedicalItems(MedicalPackageItemAddListDto request) {
    List<MedicalPackageItemAddDto> requested = request.items();
    Set<UUID> itemIds = new HashSet<>();
    Set<Integer> positions = new HashSet<>();
    List<FieldViolation> violations = new ArrayList<>();
    for (int i = 0; i < requested.size(); i++) {
      MedicalPackageItemAddDto item = requested.get(i);
      if (!itemIds.add(item.medicalItemPublicId())) {
        violations.add(
            new FieldViolation(
                "medicalItems.items[" + i + "].medicalItemPublicId",
                "Hạng mục bị trùng trong danh sách"));
      }
      if (!positions.add(item.position())) {
        violations.add(
            new FieldViolation(
                "medicalItems.items[" + i + "].position", "Vị trí bị trùng trong danh sách"));
      }
    }
    if (!violations.isEmpty()) {
      throw new BusinessException(
          CommonErrorCode.VALIDATION_ERROR, "Danh sách hạng mục không hợp lệ", violations);
    }

    Map<UUID, MedicalItem> found =
        medicalItemRepository.findAllByPublicIdIn(itemIds).stream()
            .collect(Collectors.toMap(MedicalItem::getPublicId, Function.identity()));
    String missing =
        itemIds.stream()
            .filter(id -> !found.containsKey(id))
            .map(UUID::toString)
            .collect(Collectors.joining(", "));
    if (!missing.isEmpty()) {
      throw new NotFoundException(
          CatalogErrorCode.MEDICAL_ITEM_NOT_FOUND, "Không tìm thấy hạng mục y tế: " + missing);
    }
    String inactive =
        found.values().stream()
            .filter(item -> !item.isActive())
            .map(item -> item.getPublicId().toString())
            .collect(Collectors.joining(", "));
    if (!inactive.isEmpty()) {
      throw new ConflictException(
          CatalogErrorCode.MEDICAL_ITEM_INACTIVE, "Hạng mục y tế đã ngưng hoạt động: " + inactive);
    }
    return found;
  }

  /** Items are snapshotted (name, instruction) so later edits of a MedicalItem do not alter it. */
  private static List<PackageVersionItem> toVersionItems(
      PackageVersion version,
      List<MedicalPackageItemAddDto> requested,
      Map<UUID, MedicalItem> itemsById) {
    return requested.stream()
        .map(
            request -> {
              MedicalItem item = itemsById.get(request.medicalItemPublicId());
              PackageVersionItem versionItem = new PackageVersionItem();
              versionItem.setPackageVersion(version);
              versionItem.setItem(item);
              versionItem.setItemNameSnapshot(item.getName());
              versionItem.setInstructionSnapshot(item.getInstruction());
              versionItem.setQuantity(request.quantity());
              versionItem.setPosition(request.position());
              return versionItem;
            })
        .toList();
  }

  /**
   * Closes {@code current} where the new version starts, keeping every field of {@code current}.
   */
  private PackageVersion startNextVersion(MedicalPackage medicalPackage, PackageVersion current) {
    PackageVersion next = createNewPackageVersion(NO_CHANGES, current, medicalPackage);
    current.setEffectiveTo(next.getEffectiveFrom());
    packageVersionRepository.save(next);
    return next;
  }

  private PackageVersionDetailResponseDto saveVersionItems(
      PackageVersion version, List<PackageVersionItem> rows) {
    rows.sort(Comparator.comparing(PackageVersionItem::getPosition));
    packageVersionItemRepository.saveAll(rows);
    return PackageVersionDetailResponseDto.from(version, rows);
  }

  private static boolean isItem(PackageVersionItem row, UUID medicalItemPublicId) {
    return row.getItem().getPublicId().equals(medicalItemPublicId);
  }

  private static Optional<PackageVersionItem> findRow(
      List<PackageVersionItem> rows, UUID medicalItemPublicId) {
    return rows.stream().filter(row -> isItem(row, medicalItemPublicId)).findFirst();
  }

  private static PackageVersionItem findRowOrThrow(
      List<PackageVersionItem> rows, UUID medicalItemPublicId) {
    return findRow(rows, medicalItemPublicId)
        .orElseThrow(
            () ->
                new NotFoundException(
                    CatalogErrorCode.MEDICAL_PACKAGE_ITEM_NOT_FOUND,
                    "Hạng mục không nằm trong gói khám"));
  }

  /** The position of {@code medicalItemPublicId} itself does not count as taken. */
  private static void requirePositionFree(
      List<PackageVersionItem> rows, Integer position, UUID medicalItemPublicId) {
    boolean taken =
        rows.stream()
            .anyMatch(
                row -> row.getPosition().equals(position) && !isItem(row, medicalItemPublicId));
    if (taken) {
      throw new ConflictException(
          CatalogErrorCode.MEDICAL_PACKAGE_ITEM_POSITION_TAKEN,
          "Vị trí " + position + " đã có hạng mục khác");
    }
  }

  private List<PackageVersionItem> copyVersionItems(PackageVersion from, PackageVersion to) {
    return copyVersionItems(versionItems(from), to);
  }

  /** Copies the rows as they are, keeping the old snapshots. */
  private static List<PackageVersionItem> copyVersionItems(
      List<PackageVersionItem> rows, PackageVersion to) {
    return rows.stream()
        .map(
            old -> {
              PackageVersionItem copy = new PackageVersionItem();
              copy.setPackageVersion(to);
              copy.setItem(old.getItem());
              copy.setItemNameSnapshot(old.getItemNameSnapshot());
              copy.setInstructionSnapshot(old.getInstructionSnapshot());
              copy.setQuantity(old.getQuantity());
              copy.setPosition(old.getPosition());
              return copy;
            })
        .toList();
  }
}

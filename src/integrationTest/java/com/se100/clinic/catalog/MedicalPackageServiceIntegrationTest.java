package com.se100.clinic.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.se100.clinic.AbstractIntegrationTest;
import com.se100.clinic.catalog.CatalogDtos.MedicalItemCreateDto;
import com.se100.clinic.catalog.CatalogDtos.MedicalItemResponseDto;
import com.se100.clinic.catalog.CatalogDtos.MedicalPackageCreateDto;
import com.se100.clinic.catalog.CatalogDtos.MedicalPackageItemAddDto;
import com.se100.clinic.catalog.CatalogDtos.MedicalPackageItemAddListDto;
import com.se100.clinic.catalog.CatalogDtos.MedicalPackageResponseDto;
import com.se100.clinic.catalog.CatalogDtos.MedicalPackageSearchRequestDto;
import com.se100.clinic.catalog.CatalogDtos.MedicalPackageUpdateDto;
import com.se100.clinic.catalog.enums.MedicalItemType;
import com.se100.clinic.catalog.enums.PackageClass;
import com.se100.clinic.catalog.enums.PackageStatus;
import com.se100.clinic.catalog.enums.TargetGender;
import com.se100.clinic.doctor.SpecialtyDtos.CreateSpecialtyRequest;
import com.se100.clinic.doctor.SpecialtyService;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.ConflictException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

/** Real Postgres: checks that creating a package and rolling it over to a new version persist. */
class MedicalPackageServiceIntegrationTest extends AbstractIntegrationTest {

  @Autowired private MedicalPackageService medicalPackageService;
  @Autowired private MedicalItemService medicalItemService;
  @Autowired private SpecialtyService specialtyService;

  /** One persisted item to put in a package, named uniquely so reruns never clash. */
  private MedicalPackageItemAddListDto oneItem() {
    var item =
        medicalItemService.createMedicalItem(
            new MedicalItemCreateDto(
                "Item " + UUID.randomUUID(), MedicalItemType.LAB, BigDecimal.TEN, null, null));
    return new MedicalPackageItemAddListDto(
        List.of(new MedicalPackageItemAddDto(item.publicId(), 1, 1)));
  }

  @Test
  void create_shouldPersistSpecialties_andKeepThemAcrossVersions() {
    String tag = tag();
    Long first = specialtyId();
    Long second = specialtyId();

    var created = packageIn("S" + tag, List.of(second, first, first));
    var updated =
        medicalPackageService.updateMedicalPackage(priceChange("2000000"), created.publicId());
    var listed =
        medicalPackageService.list(
            search("PKGS" + tag, null, null, null, null, null, null, null), PageRequest.of(0, 5));

    assertThat(created.specialtyIds()).containsExactly(first, second);
    assertThat(updated.specialtyIds()).containsExactly(first, second);
    assertThat(listed.getContent())
        .singleElement()
        .satisfies(row -> assertThat(row.specialtyIds()).containsExactly(first, second));
  }

  @Test
  void list_shouldFilterBySpecialty_matchingAnyOfThem() {
    String tag = tag();
    Long heart = specialtyId();
    Long bone = specialtyId();
    Long skin = specialtyId();
    packageIn("A" + tag, List.of(heart));
    packageIn("B" + tag, List.of(bone, heart));
    packageIn("C" + tag, List.of(skin));

    assertThat(codesIn(tag, List.of(heart))).containsExactly("PKGA" + tag, "PKGB" + tag);
    assertThat(codesIn(tag, List.of(bone, skin))).containsExactly("PKGB" + tag, "PKGC" + tag);
    assertThat(codesIn(tag, List.of())).hasSize(3);
    assertThat(codesIn(tag, null)).hasSize(3);
  }

  @Test
  void create_shouldSaveNothing_whenASpecialtyCannotBeUsed() {
    Long inactive = specialtyId();
    specialtyService.deactivate(inactive);

    for (Long unusable : List.of(inactive, Long.MAX_VALUE)) {
      String tag = tag();

      assertThatThrownBy(() -> packageIn(tag, List.of(unusable)))
          .isInstanceOf(BusinessException.class);

      assertThat(codesIn(tag, null)).isEmpty();
    }
  }

  private MedicalPackageResponseDto packageIn(String tag, List<Long> specialtyIds) {
    return medicalPackageService.createMedicalPackage(
        new MedicalPackageCreateDto(
            "PKG" + tag,
            "Package " + tag,
            null,
            null,
            null,
            null,
            null,
            PackageStatus.OPENING,
            new BigDecimal("1000000"),
            PackageClass.STANDARD,
            30,
            oneItem(),
            Instant.parse("2026-01-01T00:00:00Z"),
            specialtyIds));
  }

  private static MedicalPackageUpdateDto priceChange(String price) {
    return new MedicalPackageUpdateDto(
        null, null, null, null, null, null, null, new BigDecimal(price), null, null, null, null);
  }

  private List<String> codesIn(String keyword, List<Long> specialtyIds) {
    var request =
        new MedicalPackageSearchRequestDto(
            keyword, null, null, null, null, null, specialtyIds, null, null);
    return medicalPackageService
        .list(request, PageRequest.of(0, 20, Sort.by("name")))
        .map(MedicalPackageResponseDto::code)
        .getContent();
  }

  @Test
  void createThenUpdate_shouldPersistNextVersion() {
    String tag = UUID.randomUUID().toString().substring(0, 8);

    MedicalPackageResponseDto created =
        medicalPackageService.createMedicalPackage(
            new MedicalPackageCreateDto(
                "PKG" + tag,
                "Package " + tag,
                null,
                null,
                null,
                null,
                null,
                PackageStatus.OPENING,
                new BigDecimal("1000000"),
                PackageClass.STANDARD,
                30,
                oneItem(),
                Instant.parse("2026-01-01T00:00:00Z"),
                List.of(specialtyId())));

    MedicalPackageResponseDto updated =
        medicalPackageService.updateMedicalPackage(
            new MedicalPackageUpdateDto(
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                new BigDecimal("2000000"),
                null,
                null,
                null,
                null),
            created.publicId());

    assertThat(updated.publicId()).isEqualTo(created.publicId());
    assertThat(updated.code()).isEqualTo("PKG" + tag);
    assertThat(updated.price()).isEqualByComparingTo("2000000");
  }

  @Test
  void list_shouldReturnTheItemsOfTheCurrentVersion() {
    String tag = tag();
    MedicalPackageResponseDto created = newPackage("A" + tag, PackageStatus.OPENING);

    var listed =
        medicalPackageService
            .list(
                new MedicalPackageSearchRequestDto(
                    created.code(), null, null, null, null, null, null, null, null),
                PageRequest.of(0, 5))
            .getContent();

    assertThat(listed).hasSize(1);
    assertThat(listed.getFirst().medicalItems())
        .isNotEmpty()
        .isEqualTo(medicalPackageService.getMedicalPackage(created.publicId()).medicalItems());
  }

  @Test
  void list_shouldReturnOneRowPerPackage_usingCurrentVersionOnly() {
    String tag = tag();
    MedicalPackageResponseDto rolledOver = newPackage("A" + tag, PackageStatus.OPENING);
    newPackage("B" + tag, PackageStatus.CLOSING);
    // v1.0 -> v1.1: the package must still appear once, with the new price
    medicalPackageService.updateMedicalPackage(
        new MedicalPackageUpdateDto(
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            new BigDecimal("2000000"),
            null,
            null,
            null,
            null),
        rolledOver.publicId());

    var pageable = PageRequest.of(0, 10, Sort.by("name"));
    Page<MedicalPackageResponseDto> all =
        medicalPackageService.list(search(tag, null, null, null, null, null, null, null), pageable);
    Page<MedicalPackageResponseDto> closing =
        medicalPackageService.list(
            search(tag, PackageStatus.CLOSING, null, null, null, null, null, null), pageable);

    assertThat(all.getTotalElements()).isEqualTo(2);
    assertThat(all.getContent())
        .extracting(MedicalPackageResponseDto::code)
        .containsExactly("PKGA" + tag, "PKGB" + tag);
    assertThat(all.getContent().get(0).price()).isEqualByComparingTo("2000000");
    assertThat(closing.getContent())
        .extracting(MedicalPackageResponseDto::code)
        .containsExactly("PKGB" + tag);
  }

  @Test
  void list_shouldFilterByGender_returningApplicablePackages() {
    String tag = tag();
    newPackage("A" + tag, TargetGender.MALE, null, null, PackageClass.STANDARD, "1000000");
    newPackage("B" + tag, TargetGender.FEMALE, null, null, PackageClass.STANDARD, "1000000");
    newPackage("C" + tag, TargetGender.BOTH, null, null, PackageClass.STANDARD, "1000000");

    assertThat(codes(tag, TargetGender.MALE, null, null, null, null, null))
        .containsExactly("PKGA" + tag, "PKGC" + tag);
    assertThat(codes(tag, TargetGender.FEMALE, null, null, null, null, null))
        .containsExactly("PKGB" + tag, "PKGC" + tag);
    assertThat(codes(tag, TargetGender.BOTH, null, null, null, null, null))
        .containsExactly("PKGC" + tag);
  }

  @Test
  void list_shouldFilterByAgeOverlap_treatingNullBoundsAsUnbounded() {
    String tag = tag();
    newPackage("A" + tag, TargetGender.BOTH, 0, 5, PackageClass.STANDARD, "1000000");
    newPackage("B" + tag, TargetGender.BOTH, 18, 60, PackageClass.STANDARD, "1000000");
    newPackage("C" + tag, TargetGender.BOTH, null, null, PackageClass.STANDARD, "1000000");

    assertThat(codes(tag, null, null, 30, 40, null, null))
        .containsExactly("PKGB" + tag, "PKGC" + tag);
    assertThat(codes(tag, null, null, 3, 10, null, null))
        .containsExactly("PKGA" + tag, "PKGC" + tag);
    // only one bound given
    assertThat(codes(tag, null, null, 70, null, null, null)).containsExactly("PKGC" + tag);
    assertThat(codes(tag, null, null, null, 2, null, null))
        .containsExactly("PKGA" + tag, "PKGC" + tag);
  }

  @Test
  void list_shouldFilterByPriceRange_inclusive() {
    String tag = tag();
    newPackage("A" + tag, TargetGender.BOTH, null, null, PackageClass.STANDARD, "1000000");
    newPackage("B" + tag, TargetGender.BOTH, null, null, PackageClass.STANDARD, "2000000");
    newPackage("C" + tag, TargetGender.BOTH, null, null, PackageClass.STANDARD, "3000000");

    var two = new BigDecimal("2000000");
    var three = new BigDecimal("3000000");
    assertThat(codes(tag, null, null, null, null, two, three))
        .containsExactly("PKGB" + tag, "PKGC" + tag);
    assertThat(codes(tag, null, null, null, null, new BigDecimal("2500000"), null))
        .containsExactly("PKGC" + tag);
    assertThat(codes(tag, null, null, null, null, null, new BigDecimal("1000000")))
        .containsExactly("PKGA" + tag);
  }

  @Test
  void list_shouldFilterByPackageClass_andMatchKeywordByCodeIgnoringCase() {
    String tag = tag();
    newPackage("A" + tag, TargetGender.BOTH, null, null, PackageClass.STANDARD, "1000000");
    newPackage("B" + tag, TargetGender.BOTH, null, null, PackageClass.ADVANCED, "1000000");

    assertThat(codes(tag, null, PackageClass.ADVANCED, null, null, null, null))
        .containsExactly("PKGB" + tag);
    // keyword is a code, upper-cased: the match must be case-insensitive and include code
    assertThat(codes(("PKGA" + tag).toUpperCase(), null, null, null, null, null, null))
        .containsExactly("PKGA" + tag);
  }

  private static String tag() {
    return UUID.randomUUID().toString().substring(0, 8);
  }

  private static MedicalPackageSearchRequestDto search(
      String keyword,
      PackageStatus status,
      TargetGender gender,
      PackageClass packageClass,
      Integer minAge,
      Integer maxAge,
      BigDecimal minPrice,
      BigDecimal maxPrice) {
    return new MedicalPackageSearchRequestDto(
        keyword, status, gender, packageClass, minAge, maxAge, null, minPrice, maxPrice);
  }

  /** Package codes matching the filters, ordered by name (A, B, C ...). */
  private List<String> codes(
      String keyword,
      TargetGender gender,
      PackageClass packageClass,
      Integer minAge,
      Integer maxAge,
      BigDecimal minPrice,
      BigDecimal maxPrice) {
    var request = search(keyword, null, gender, packageClass, minAge, maxAge, minPrice, maxPrice);
    return medicalPackageService
        .list(request, PageRequest.of(0, 20, Sort.by("name")))
        .map(MedicalPackageResponseDto::code)
        .getContent();
  }

  private MedicalPackageResponseDto newPackage(String suffix, PackageStatus status) {
    return newPackage(
        suffix, status, TargetGender.BOTH, null, null, PackageClass.STANDARD, "1000000");
  }

  private MedicalPackageResponseDto newPackage(
      String suffix,
      TargetGender gender,
      Integer minAge,
      Integer maxAge,
      PackageClass packageClass,
      String price) {
    return newPackage(suffix, PackageStatus.OPENING, gender, minAge, maxAge, packageClass, price);
  }

  private MedicalPackageResponseDto newPackage(
      String suffix,
      PackageStatus status,
      TargetGender gender,
      Integer minAge,
      Integer maxAge,
      PackageClass packageClass,
      String price) {
    return medicalPackageService.createMedicalPackage(
        new MedicalPackageCreateDto(
            "PKG" + suffix,
            "Package " + suffix,
            null,
            gender,
            minAge,
            maxAge,
            null,
            status,
            new BigDecimal(price),
            packageClass,
            30,
            oneItem(),
            Instant.parse("2026-01-01T00:00:00Z"),
            List.of(specialtyId())));
  }

  /**
   * Runs the tasks on separate threads, released together by a latch so they really overlap, and
   * returns each outcome: the value, or the exception it threw.
   */
  private static <T> List<Object> runConcurrently(List<Callable<T>> tasks) throws Exception {
    var pool = Executors.newFixedThreadPool(tasks.size());
    var start = new CountDownLatch(1);
    try {
      List<Future<Object>> futures =
          tasks.stream()
              .map(
                  task ->
                      pool.submit(
                          () -> {
                            start.await();
                            try {
                              return (Object) task.call();
                            } catch (Exception e) {
                              return e;
                            }
                          }))
              .toList();
      start.countDown();
      List<Object> outcomes = new ArrayList<>();
      for (var future : futures) {
        outcomes.add(future.get(30, TimeUnit.SECONDS));
      }
      return outcomes;
    } finally {
      pool.shutdownNow();
    }
  }

  private MedicalItemResponseDto createItem() {
    return medicalItemService.createMedicalItem(
        new MedicalItemCreateDto(
            "Item " + UUID.randomUUID(), MedicalItemType.LAB, BigDecimal.TEN, null, null));
  }

  private List<String> versionNames(UUID packagePublicId) {
    return medicalPackageService
        .listVersions(packagePublicId, PageRequest.of(0, 50, Sort.by("effectiveFrom")))
        .map(CatalogDtos.PackageVersionResponseDto::version)
        .toList();
  }

  @Test
  void addPackageItem_shouldRunOneAfterAnother_whenTwoRequestsOverlap() throws Exception {
    MedicalPackageResponseDto created = newPackage(tag(), PackageStatus.OPENING);
    var second = createItem();
    var third = createItem();

    List<Object> outcomes =
        runConcurrently(
            List.of(
                () ->
                    medicalPackageService.addPackageItem(
                        created.publicId(), new MedicalPackageItemAddDto(second.publicId(), 1, 2)),
                () ->
                    medicalPackageService.addPackageItem(
                        created.publicId(), new MedicalPackageItemAddDto(third.publicId(), 1, 3))));

    // without the row lock one of them hits the unique (package_id, version) constraint
    assertThat(outcomes).noneMatch(outcome -> outcome instanceof Exception);
    assertThat(versionNames(created.publicId())).containsExactly("v1.0", "v1.1", "v1.2");
    assertThat(medicalPackageService.getMedicalPackage(created.publicId()).medicalItems())
        .hasSize(3);
  }

  @Test
  void addPackageItem_shouldAddOnce_whenTheSameRequestIsSentTwiceAtTheSameTime() throws Exception {
    MedicalPackageResponseDto created = newPackage(tag(), PackageStatus.OPENING);
    var extra = createItem();
    var request = new MedicalPackageItemAddDto(extra.publicId(), 1, 2);

    List<Object> outcomes =
        runConcurrently(
            List.of(
                () -> medicalPackageService.addPackageItem(created.publicId(), request),
                () -> medicalPackageService.addPackageItem(created.publicId(), request)));

    assertThat(outcomes).filteredOn(outcome -> !(outcome instanceof Exception)).hasSize(1);
    assertThat(outcomes)
        .filteredOn(outcome -> outcome instanceof Exception)
        .singleElement()
        .isInstanceOfSatisfying(
            ConflictException.class,
            e ->
                assertThat(e.getErrorCode())
                    .isEqualTo(CatalogErrorCode.MEDICAL_PACKAGE_ITEM_EXISTS));
    assertThat(versionNames(created.publicId())).containsExactly("v1.0", "v1.1");
  }

  @Test
  void updatePackageItem_shouldRollOnlyOneVersion_whenTheSameChangeIsSentTwice() throws Exception {
    MedicalPackageResponseDto created = newPackage(tag(), PackageStatus.OPENING);
    UUID itemId =
        medicalPackageService
            .getMedicalPackage(created.publicId())
            .medicalItems()
            .get(0)
            .medicalItemPublicId();
    var change = new CatalogDtos.MedicalPackageItemUpdateDto(9, 1);

    List<Object> outcomes =
        runConcurrently(
            List.of(
                () -> medicalPackageService.updatePackageItem(created.publicId(), itemId, change),
                () -> medicalPackageService.updatePackageItem(created.publicId(), itemId, change)));

    assertThat(outcomes).noneMatch(outcome -> outcome instanceof Exception);
    assertThat(versionNames(created.publicId())).containsExactly("v1.0", "v1.1");
  }

  private Long specialtyId() {
    String tag = UUID.randomUUID().toString().substring(0, 8);
    return specialtyService
        .create(new CreateSpecialtyRequest("SP" + tag, "Specialty " + tag, null))
        .id();
  }
}

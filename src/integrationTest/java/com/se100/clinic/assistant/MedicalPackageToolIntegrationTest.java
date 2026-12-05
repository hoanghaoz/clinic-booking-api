package com.se100.clinic.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import com.se100.clinic.AbstractIntegrationTest;
import com.se100.clinic.catalog.CatalogDtos.MedicalItemCreateDto;
import com.se100.clinic.catalog.CatalogDtos.MedicalPackageCreateDto;
import com.se100.clinic.catalog.CatalogDtos.MedicalPackageItemAddDto;
import com.se100.clinic.catalog.CatalogDtos.MedicalPackageItemAddListDto;
import com.se100.clinic.catalog.CatalogDtos.MedicalPackageResponseDto;
import com.se100.clinic.catalog.CatalogDtos.MedicalPackageSearchRequestDto;
import com.se100.clinic.catalog.CatalogDtos.MedicalPackageUpdateDto;
import com.se100.clinic.catalog.MedicalItemService;
import com.se100.clinic.catalog.MedicalPackageService;
import com.se100.clinic.catalog.enums.MedicalItemType;
import com.se100.clinic.catalog.enums.PackageClass;
import com.se100.clinic.catalog.enums.PackageStatus;
import com.se100.clinic.doctor.SpecialtyDtos.CreateSpecialtyRequest;
import com.se100.clinic.doctor.SpecialtyService;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;

/** The package lookups against the real database. */
class MedicalPackageToolIntegrationTest extends AbstractIntegrationTest {
  @Autowired private MedicalPackageTool tool;
  @Autowired private MedicalPackageService packages;
  @Autowired private MedicalItemService items;
  @Autowired private SpecialtyService specialties;

  @Test
  void searchPackages_shouldMatchTheDescription_ofTheCurrentVersionOnly() {
    String word = "tamsoat" + tag();
    var created = newPackage("Tầm soát " + word.toUpperCase(), PackageStatus.OPENING);
    // A second version with a new price: the old one must not come back.
    packages.updateMedicalPackage(price("2000000"), created.publicId());

    var found = tool.searchPackages(word, null, null, null, null);

    assertThat(found.items())
        .singleElement()
        .satisfies(
            row -> {
              assertThat(row.publicId()).isEqualTo(created.publicId());
              assertThat(row.price()).isEqualByComparingTo("2000000");
            });
    assertThat(tool.getPackage(created.publicId().toString()).medicalItems()).hasSize(1);
  }

  @Test
  void searchPackages_shouldNotOfferAPackageThatIsClosed() {
    String word = "dong" + tag();
    newPackage("Gói " + word, PackageStatus.CLOSING);

    assertThat(tool.searchPackages(word, null, null, null, null).items()).isEmpty();
  }

  @Test
  void theCatalogListKeyword_shouldStillMatchOnlyNameAndCode() {
    String word = "mota" + tag();
    newPackage("Mô tả " + word, PackageStatus.OPENING);

    var request =
        new MedicalPackageSearchRequestDto(word, null, null, null, null, null, null, null, null);

    assertThat(packages.list(request, PageRequest.of(0, 5))).isEmpty();
  }

  private MedicalPackageResponseDto newPackage(String description, PackageStatus status) {
    String tag = tag();
    var item =
        items.createMedicalItem(
            new MedicalItemCreateDto(
                "Item " + UUID.randomUUID(), MedicalItemType.LAB, BigDecimal.TEN, null, null));
    var specialty = specialties.create(new CreateSpecialtyRequest("MT" + tag, "Khoa " + tag, null));
    return packages.createMedicalPackage(
        new MedicalPackageCreateDto(
            "MT" + tag,
            "Package " + tag,
            description,
            null,
            null,
            null,
            null,
            status,
            new BigDecimal("1000000"),
            PackageClass.STANDARD,
            30,
            new MedicalPackageItemAddListDto(
                List.of(new MedicalPackageItemAddDto(item.publicId(), 1, 1))),
            null,
            List.of(specialty.id())));
  }

  private static MedicalPackageUpdateDto price(String price) {
    return new MedicalPackageUpdateDto(
        null, null, null, null, null, null, null, new BigDecimal(price), null, null, null, null);
  }

  private static String tag() {
    return UUID.randomUUID().toString().substring(0, 8);
  }
}

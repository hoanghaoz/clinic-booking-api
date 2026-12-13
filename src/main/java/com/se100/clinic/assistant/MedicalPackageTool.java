package com.se100.clinic.assistant;

import com.se100.clinic.catalog.CatalogDtos.MedicalPackageDetailResponseDto;
import com.se100.clinic.catalog.CatalogDtos.MedicalPackageResponseDto;
import com.se100.clinic.catalog.CatalogDtos.MedicalPackageSearchRequestDto;
import com.se100.clinic.catalog.MedicalPackageService;
import com.se100.clinic.catalog.enums.PackageStatus;
import com.se100.clinic.catalog.enums.TargetGender;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

/** Medical packages. The catalog is public, so its responses are passed on as they are. */
@Component
@RequiredArgsConstructor
class MedicalPackageTool implements AssistantTool {
  // Packages carry long texts, and every row is sent back to the model on each later step.
  static final int MAX_PACKAGES = 10;

  private final MedicalPackageService packages;

  @Tool(
      name = "search_packages",
      description =
          "Packages on sale, cheapest first, at most 10: publicId, name, description, price in VND, gender, ages, preparation. If truncated, narrow the filters")
  Rows<MedicalPackageResponseDto> searchPackages(
      @ToolParam(
              required = false,
              description = "Short Vietnamese phrase with diacritics, e.g. tim mạch")
          String keyword,
      @ToolParam(required = false, description = "MALE or FEMALE") TargetGender gender,
      @ToolParam(required = false, description = "Age of the patient") Integer age,
      @ToolParam(required = false, description = "Highest price in VND") BigDecimal maxPrice,
      @ToolParam(required = false, description = "From list_specialties") Long specialtyId) {
    var request =
        new MedicalPackageSearchRequestDto(
            AssistantTool.keyword(keyword),
            PackageStatus.OPENING,
            gender,
            null,
            age,
            age,
            specialtyId == null ? null : List.of(specialtyId),
            null,
            maxPrice);
    // Items would cost tokens on every row; the model reads them with get_package.
    return Rows.of(
        packages
            .search(request, PageRequest.of(0, MAX_PACKAGES, Sort.by("price", "name", "id")))
            .map(MedicalPackageResponseDto::withoutMedicalItems));
  }

  @Tool(name = "get_package", description = "One package with its exam items")
  MedicalPackageDetailResponseDto getPackage(
      @ToolParam(description = "From search_packages") String publicId) {
    return packages.getMedicalPackage(UUID.fromString(publicId));
  }
}

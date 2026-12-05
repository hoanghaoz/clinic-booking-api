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
import org.springframework.stereotype.Component;

/** Medical packages. The catalog is public, so its responses are passed on as they are. */
@Component
@RequiredArgsConstructor
class MedicalPackageTool implements AssistantTool {
  private final MedicalPackageService packages;

  @Tool(
      name = "search_packages",
      description =
          "Searches the medical packages currently on offer, cheapest first: publicId, name,"
              + " description, price in VND, gender, age range and preparation instructions")
  Rows<MedicalPackageResponseDto> searchPackages(
      @ToolParam(
              required = false,
              description =
                  "A short phrase from the package name or description, in Vietnamese with"
                      + " diacritics, for example: tim mạch")
          String keyword,
      @ToolParam(
              required = false,
              description = "Gender of the person to be examined: MALE or FEMALE")
          TargetGender gender,
      @ToolParam(required = false, description = "Age of the person to be examined") Integer age,
      @ToolParam(required = false, description = "Highest price, in VND") BigDecimal maxPrice,
      @ToolParam(required = false, description = "A specialty id returned by list_specialties")
          Long specialtyId) {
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
    return Rows.of(packages.search(request, AssistantTool.firstPage("price", "name", "id")));
  }

  @Tool(
      name = "get_package",
      description = "One medical package with the examination items it includes")
  MedicalPackageDetailResponseDto getPackage(
      @ToolParam(description = "A publicId returned by search_packages") String publicId) {
    return packages.getMedicalPackage(UUID.fromString(publicId));
  }
}

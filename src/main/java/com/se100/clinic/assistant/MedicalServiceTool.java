package com.se100.clinic.assistant;

import com.se100.clinic.catalog.CatalogBookingService;
import com.se100.clinic.catalog.CatalogBookingService.StandaloneService;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.stereotype.Component;

/** Standalone services. The catalog is public, so its records are passed on as they are. */
@Component
@RequiredArgsConstructor
class MedicalServiceTool implements AssistantTool {
  private final CatalogBookingService catalog;

  @Tool(
      name = "list_services",
      description = "Bookable single services: publicId, name, price in VND, minutes, gender, ages")
  Rows<StandaloneService> listServices() {
    return Rows.of(catalog.listServices(AssistantTool.firstPage("name", "id")));
  }
}

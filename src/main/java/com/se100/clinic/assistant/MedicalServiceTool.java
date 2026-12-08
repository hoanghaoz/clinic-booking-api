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
      description =
          "Lists the standalone medical services that can be booked on their own: publicId, name,"
              + " price in VND, duration in minutes, gender and age range")
  Rows<StandaloneService> listServices() {
    return Rows.of(catalog.listServices(AssistantTool.firstPage("name", "id")));
  }
}

package com.se100.clinic.assistant;

import com.se100.clinic.doctor.SpecialtyService;
import com.se100.clinic.facility.FacilitySchedulingService;
import com.se100.clinic.facility.FacilitySchedulingService.BookingClinic;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/** Clinics and specialties. */
@Component
@RequiredArgsConstructor
class ClinicTool implements AssistantTool {
  private final FacilitySchedulingService facilities;
  private final SpecialtyService specialties;

  // Without the audit fields of the module's response.
  record Specialty(Long id, String name, String description) {}

  @Tool(name = "list_clinics", description = "Open clinic branches: id, name, address")
  Rows<BookingClinic> listClinics() {
    return Rows.of(facilities.openClinics(AssistantTool.firstPage("name", "id")));
  }

  @Tool(name = "list_specialties", description = "Active specialties: id, name, description")
  Rows<Specialty> listSpecialties(
      @ToolParam(
              required = false,
              description = "Part of a Vietnamese name with diacritics; omit for all")
          String keyword) {
    return Rows.of(
        specialties
            .list(AssistantTool.keyword(keyword), true, AssistantTool.firstPage("name", "id"))
            .map(found -> new Specialty(found.id(), found.name(), found.description())));
  }
}

package com.se100.clinic.assistant;

import com.se100.clinic.doctor.DoctorDtos;
import com.se100.clinic.doctor.DoctorService;
import com.se100.clinic.employee.enums.EmployeeStatus;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class DoctorTool implements AssistantTool {
  private final DoctorService doctorService;

  @Tool(
      name = "list_doctors",
      description =
          "Searches the doctors currently working: id, name, degree and specialty names. The list"
              + " covers all clinics together and does not say where a doctor works or when they"
              + " are free; use find_slots for that")
  Rows<DoctorCard> getDoctors(
      @ToolParam(
              required = false,
              description =
                  "Part of a doctor's name, in Vietnamese with diacritics, without titles such as"
                      + " BS; omit to list them all")
          String keyword,
      @ToolParam(required = false, description = "A specialty id returned by list_specialties")
          Long specialtyId) {
    var doctors =
        doctorService.list(
            AssistantTool.keyword(keyword),
            specialtyId,
            EmployeeStatus.WORKING,
            AssistantTool.firstPage("name", "id"));
    var response =
        doctors.map(
            d ->
                DoctorCard.of(
                    d.id(),
                    d.name(),
                    d.degree(),
                    d.specialties().stream()
                        .filter(DoctorDtos.DoctorSpecialtyResponse::active)
                        .map(DoctorDtos.DoctorSpecialtyResponse::name)
                        .toList()));
    return Rows.of(response);
  }

  record DoctorCard(Long id, String name, String degree, List<String> specialtyNames) {
    static DoctorCard of(Long id, String name, String degree, List<String> specialtyNames) {
      return new DoctorCard(id, name, degree, specialtyNames);
    }
  }
}

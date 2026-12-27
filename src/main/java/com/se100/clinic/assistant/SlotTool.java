package com.se100.clinic.assistant;

import com.se100.clinic.appointment.AppointmentBookingService;
import com.se100.clinic.appointment.BookingDtos.Availability;
import com.se100.clinic.appointment.BookingDtos.CreateRequest;
import com.se100.clinic.assistant.AssistantDtos.Slot;
import com.se100.clinic.doctor.DoctorSchedulingService;
import com.se100.clinic.facility.FacilitySchedulingService;
import com.se100.clinic.schedule.ScheduleDtos.AvailableWindow;
import com.se100.clinic.shared.error.BusinessException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Free appointment slots. It only looks slots up: the patient books by tapping a card, through the
 * appointment endpoint, which checks everything again.
 *
 * <p>Who is asking comes from the {@link ToolContext} the application sets, never from an argument
 * the model wrote.
 */
@Component
class SlotTool implements AssistantTool {
  static final String USER_ID = "userId";
  static final String SHELF = "shelf";
  static final int MAX_DAYS = 7;
  static final int MAX_OFFERS = 10;

  private static final DateTimeFormatter LOCAL_TIME =
      DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

  private final AppointmentBookingService booking;
  private final DoctorSchedulingService doctors;
  private final FacilitySchedulingService facilities;
  private final ZoneId zone;

  SlotTool(
      AppointmentBookingService booking,
      DoctorSchedulingService doctors,
      FacilitySchedulingService facilities,
      @Value("${app.timezone}") String timezone) {
    this.booking = booking;
    this.doctors = doctors;
    this.facilities = facilities;
    this.zone = ZoneId.of(timezone);
  }

  /** {@code userId} is {@code null} for a guest, who has no entry. */
  static Map<String, Object> context(Long userId, SlotShelf shelf) {
    return userId == null ? Map.of(SHELF, shelf) : Map.of(USER_ID, userId, SHELF, shelf);
  }

  private String local(Instant instant) {
    return LOCAL_TIME.format(instant.atZone(zone));
  }

  /** The date, or {@code null} when it is missing or not written as yyyy-MM-dd. */
  private static LocalDate date(String raw) {
    try {
      return raw == null ? null : LocalDate.parse(raw.trim());
    } catch (DateTimeParseException e) {
      return null;
    }
  }

  /** The clinic-local start times asked for; {@code from} counts, {@code before} does not. */
  private record Hours(LocalTime from, LocalTime before) {
    boolean contains(LocalTime start) {
      return (from == null || !start.isBefore(from)) && (before == null || start.isBefore(before));
    }
  }

  /** {@code null} when there is no bound; throws when it is not written as HH:mm. */
  private static LocalTime time(String raw) {
    return raw == null || raw.isBlank() ? null : LocalTime.parse(raw.trim());
  }

  private static UUID uuid(String raw) {
    return raw == null || raw.isBlank() ? null : UUID.fromString(raw.trim());
  }

  private static String invalid(
      Long clinicId,
      LocalDate from,
      LocalDate to,
      UUID packageId,
      UUID serviceId,
      Long specialtyId) {
    if (clinicId == null) {
      return "Cần chọn cơ sở: gọi list_clinics để lấy id theo tên người dùng nói";
    }
    if ((packageId == null) == (serviceId == null)) {
      return "Cần đúng một gói khám hoặc một dịch vụ: gọi search_packages hoặc list_services để lấy publicId";
    }
    if (serviceId != null && specialtyId == null) {
      return "Dịch vụ lẻ cần chọn thêm chuyên khoa";
    }
    if (to.isBefore(from) || ChronoUnit.DAYS.between(from, to) >= MAX_DAYS) {
      return "Chỉ tìm tối đa " + MAX_DAYS + " ngày mỗi lần, ngày kết thúc không trước ngày bắt đầu";
    }
    return null;
  }

  @Tool(
      name = "find_slots",
      description =
          "Free slots at one clinic; books nothing. Give exactly one of packagePublicId or servicePublicId; a service also needs specialtyId. Returns only the earliest ones: truncated=true means there are later ones, reachable with fromTime. Pass the refs to show_slots")
  Object findSlots(
      ToolContext context,
      @ToolParam(description = "From list_clinics") Long clinicId,
      @ToolParam(description = "First day, yyyy-MM-dd") String fromDate,
      @ToolParam(description = "Last day, yyyy-MM-dd; 7 days at most in total") String toDate,
      @ToolParam(required = false, description = "From search_packages") String packagePublicId,
      @ToolParam(required = false, description = "From list_services") String servicePublicId,
      @ToolParam(required = false, description = "From list_specialties") Long specialtyId,
      @ToolParam(required = false, description = "Only this doctor, from list_doctors")
          Long doctorId,
      @ToolParam(required = false, description = "Starts at or after, HH:mm; afternoon is 12:00")
          String fromTime,
      @ToolParam(required = false, description = "Starts before, HH:mm; morning is 12:00")
          String beforeTime) {
    Long userId = (Long) context.getContext().get(USER_ID);
    SlotShelf shelf = (SlotShelf) context.getContext().get(SHELF);
    LocalDate from = date(fromDate);
    LocalDate to = date(toDate);
    if (from == null || to == null) {
      return new Failure("fromDate và toDate phải có dạng yyyy-MM-dd, ví dụ 2026-12-07");
    }
    Hours hours;
    try {
      hours = new Hours(time(fromTime), time(beforeTime));
    } catch (DateTimeParseException e) {
      return new Failure("fromTime và beforeTime phải có dạng HH:mm, ví dụ 14:00");
    }
    UUID packageId;
    UUID serviceId;
    try {
      packageId = uuid(packagePublicId);
      serviceId = uuid(servicePublicId);
    } catch (IllegalArgumentException e) {
      return new Failure(
          "Mã gói khám hoặc dịch vụ không hợp lệ: dùng publicId do search_packages hoặc list_services trả về,"
              + " không dùng tên");
    }
    String invalid = invalid(clinicId, from, to, packageId, serviceId, specialtyId);
    if (invalid != null) {
      return new Failure(invalid);
    }
    try {
      var found =
          booking.availableToView(
              userId,
              clinicId,
              doctorId,
              specialtyId,
              packageId,
              serviceId,
              from,
              to,
              AssistantTool.firstPage("workDate", "startAt"));
      List<Availability> schedules = found.getContent();
      return offers(shelf, schedules, hours, found.hasNext(), packageId, serviceId);
    } catch (BusinessException e) {
      return new Failure(e.getMessage());
    }
  }

  @Tool(name = "show_slots", description = "Shows up to 6 slots as cards the patient can tap")
  Shown showSlots(
      ToolContext context,
      @ToolParam(description = "Refs from this turn's find_slots, e.g. s1") List<String> refs) {
    SlotShelf shelf = (SlotShelf) context.getContext().get(SHELF);
    return new Shown(shelf.show(refs == null ? List.of() : refs));
  }

  private Offers offers(
      SlotShelf shelf,
      List<Availability> schedules,
      Hours hours,
      boolean more,
      UUID packageId,
      UUID serviceId) {
    Map<Long, String> names = new HashMap<>();
    Map<Long, String> clinics = new HashMap<>();
    List<Offer> offers = new ArrayList<>();
    BigDecimal price = null;
    boolean truncated = more;
    for (Availability availability : schedules) {
      if (availability.full()) {
        continue;
      }
      price = price == null ? availability.price() : price;
      for (AvailableWindow window : availability.windows()) {
        if (!hours.contains(LocalTime.ofInstant(window.startAt(), zone))) {
          continue;
        }
        if (offers.size() == MAX_OFFERS) {
          truncated = true;
          break;
        }
        String doctor = names.computeIfAbsent(window.doctorId(), doctors::name);
        var booking =
            new CreateRequest(
                window.schedulePublicId(),
                window.clinicId(),
                window.doctorId(),
                window.startAt(),
                packageId,
                availability.packageVersion(),
                serviceId);
        String clinic = clinics.computeIfAbsent(window.clinicId(), facilities::clinicName);
        var card =
            new Slot(
                doctor, clinic, window.startAt(), window.endAt(), availability.price(), booking);
        offers.add(new Offer(shelf.keep(card), window.doctorId(), doctor, local(window.startAt())));
      }
    }
    return new Offers(price, offers, truncated);
  }

  /**
   * What the model sees of a slot. {@code start} is local time (the clinic's zone), so a time the
   * model repeats to the patient is right; the visit lasts as long as the package says.
   */
  record Offer(String ref, Long doctorId, String doctorName, String start) {}

  record Offers(BigDecimal price, List<Offer> slots, boolean truncated) {}

  /** A reason the model can explain to the patient. */
  record Failure(String error) {}

  record Shown(int cards) {}
}

package com.se100.clinic.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.se100.clinic.appointment.AppointmentBookingService;
import com.se100.clinic.appointment.BookingDtos.Availability;
import com.se100.clinic.assistant.SlotTool.Failure;
import com.se100.clinic.assistant.SlotTool.Offers;
import com.se100.clinic.doctor.DoctorSchedulingService;
import com.se100.clinic.facility.FacilitySchedulingService;
import com.se100.clinic.schedule.ScheduleDtos.AvailableWindow;
import com.se100.clinic.shared.error.BusinessException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

class SlotToolTest {
  private static final Long USER_ID = 7L;
  private static final String FROM = "2026-12-07";
  private static final String TO = "2026-12-09";
  private static final UUID PACKAGE = UUID.randomUUID();
  private static final UUID SCHEDULE = UUID.randomUUID();

  private final AppointmentBookingService booking = mock(AppointmentBookingService.class);
  private final DoctorSchedulingService doctors = mock(DoctorSchedulingService.class);
  private final FacilitySchedulingService facilities = mock(FacilitySchedulingService.class);
  private final SlotTool tool = new SlotTool(booking, doctors, facilities, "Asia/Ho_Chi_Minh");
  private final SlotShelf shelf = new SlotShelf();
  private final ToolContext context = new ToolContext(SlotTool.context(USER_ID, shelf));

  @Test
  void findSlots_shouldGiveTheModelRefsAndNothingElseToBookWith() {
    when(doctors.name(5L)).thenReturn("Nguyễn Văn A");
    when(booking.availableToView(any(), any(), any(), any(), any(), any(), any(), any(), any()))
        .thenReturn(new PageImpl<>(List.of(availability(2, false))));

    var result =
        (Offers)
            tool.findSlots(context, 3L, FROM, TO, PACKAGE.toString(), null, null, null, null, null);

    assertThat(result.price()).isEqualByComparingTo("500000");
    assertThat(result.truncated()).isFalse();
    assertThat(result.slots())
        .extracting("ref", "doctorId", "doctorName")
        .containsExactly(tuple("s1", 5L, "Nguyễn Văn A"), tuple("s2", 5L, "Nguyễn Văn A"));
  }

  @Test
  void findSlots_shouldKeepTheBookingBodyOnTheServer() {
    when(doctors.name(5L)).thenReturn("Nguyễn Văn A");
    when(booking.availableToView(any(), any(), any(), any(), any(), any(), any(), any(), any()))
        .thenReturn(new PageImpl<>(List.of(availability(1, false))));

    tool.findSlots(context, 3L, FROM, TO, PACKAGE.toString(), null, null, null, null, null);
    tool.showSlots(context, List.of("s1"));

    var card = shelf.shown().getFirst();
    assertThat(card.doctorName()).isEqualTo("Nguyễn Văn A");
    assertThat(card.booking().schedulePublicId()).isEqualTo(SCHEDULE);
    assertThat(card.booking().clinicId()).isEqualTo(3L);
    assertThat(card.booking().doctorId()).isEqualTo(5L);
    assertThat(card.booking().packagePublicId()).isEqualTo(PACKAGE);
    assertThat(card.booking().packageVersion()).isEqualTo("v1");
    assertThat(card.booking().servicePublicId()).isNull();
  }

  @Test
  void findSlots_shouldAskForTheUserFromTheContext() {
    when(booking.availableToView(any(), any(), any(), any(), any(), any(), any(), any(), any()))
        .thenReturn(new PageImpl<>(List.of()));

    tool.findSlots(context, 3L, FROM, TO, PACKAGE.toString(), null, null, null, null, null);

    verify(booking)
        .availableToView(
            eq(USER_ID),
            eq(3L),
            isNull(),
            isNull(),
            eq(PACKAGE),
            isNull(),
            eq(LocalDate.parse(FROM)),
            eq(LocalDate.parse(TO)),
            any());
  }

  @Test
  void findSlots_shouldWorkForAGuest_andNameTheClinicOnTheCard() {
    when(doctors.name(5L)).thenReturn("Nguyễn Văn A");
    when(facilities.clinicName(3L)).thenReturn("Cơ sở Quận 1");
    when(booking.availableToView(any(), any(), any(), any(), any(), any(), any(), any(), any()))
        .thenReturn(new PageImpl<>(List.of(availability(1, false))));
    var guest = new ToolContext(SlotTool.context(null, shelf));

    tool.findSlots(guest, 3L, FROM, TO, PACKAGE.toString(), null, null, null, null, null);
    tool.showSlots(guest, List.of("s1"));

    verify(booking)
        .availableToView(isNull(), eq(3L), any(), any(), any(), any(), any(), any(), any());
    assertThat(shelf.shown().getFirst().clinicName()).isEqualTo("Cơ sở Quận 1");
  }

  @Test
  void findSlots_shouldSkipFullSchedules() {
    when(booking.availableToView(any(), any(), any(), any(), any(), any(), any(), any(), any()))
        .thenReturn(new PageImpl<>(List.of(availability(0, true))));

    var result =
        (Offers)
            tool.findSlots(context, 3L, FROM, TO, PACKAGE.toString(), null, null, null, null, null);

    assertThat(result.slots()).isEmpty();
  }

  @Test
  void findSlots_shouldSayWhenThereAreMoreSlotsThanItGave() {
    when(doctors.name(5L)).thenReturn("Nguyễn Văn A");
    when(booking.availableToView(any(), any(), any(), any(), any(), any(), any(), any(), any()))
        .thenReturn(new PageImpl<>(List.of(availability(SlotTool.MAX_OFFERS + 5, false))));

    var result =
        (Offers)
            tool.findSlots(context, 3L, FROM, TO, PACKAGE.toString(), null, null, null, null, null);

    assertThat(result.slots()).hasSize(SlotTool.MAX_OFFERS);
    assertThat(result.truncated()).isTrue();
  }

  /** The cap keeps the earliest slots, so a later time of day must be filtered before it. */
  @Test
  void findSlots_shouldReachTheAfternoon_byFilteringBeforeTheCap() {
    givenSlotsEveryTwentyMinutesFromEight(30);

    var result =
        (Offers)
            tool.findSlots(
                context, 3L, FROM, TO, PACKAGE.toString(), null, null, null, "13:00", null);

    assertThat(result.slots())
        .hasSize(SlotTool.MAX_OFFERS)
        .first()
        .extracting("start")
        .isEqualTo("2026-12-07 13:00");
    assertThat(result.truncated()).isTrue();
  }

  @Test
  void findSlots_shouldOnlyOfferStartsBeforeTheEndTime() {
    givenSlotsEveryTwentyMinutesFromEight(30);

    var result =
        (Offers)
            tool.findSlots(
                context, 3L, FROM, TO, PACKAGE.toString(), null, null, null, null, "09:00");

    assertThat(result.slots())
        .extracting("start")
        .containsExactly("2026-12-07 08:00", "2026-12-07 08:20", "2026-12-07 08:40");
    assertThat(result.truncated()).isFalse();
  }

  @Test
  void findSlots_shouldNameTheTimeFormat_whenATimeIsNotWellFormed() {
    var bad =
        (Failure)
            tool.findSlots(
                context, 3L, FROM, TO, PACKAGE.toString(), null, null, null, "buổi chiều", null);

    assertThat(bad.error()).contains("HH:mm");
    verify(booking, never())
        .availableToView(any(), any(), any(), any(), any(), any(), any(), any(), any());
  }

  @Test
  void findSlots_shouldSayWhenThePageHasMoreSchedules() {
    when(booking.availableToView(any(), any(), any(), any(), any(), any(), any(), any(), any()))
        .thenReturn(new PageImpl<>(List.of(availability(0, false)), PageRequest.of(0, 1), 2));

    var result =
        (Offers)
            tool.findSlots(context, 3L, FROM, TO, PACKAGE.toString(), null, null, null, null, null);

    assertThat(result.truncated()).isTrue();
  }

  @Test
  void findSlots_shouldFail_whenNeitherPackageNorServiceIsGiven() {
    assertThat(tool.findSlots(context, 3L, FROM, TO, null, null, null, null, null, null))
        .isInstanceOf(Failure.class);
    verify(booking, never())
        .availableToView(any(), any(), any(), any(), any(), any(), any(), any(), any());
  }

  @Test
  void findSlots_shouldFail_whenBothPackageAndServiceAreGiven() {
    var both =
        tool.findSlots(
            context,
            3L,
            FROM,
            TO,
            PACKAGE.toString(),
            UUID.randomUUID().toString(),
            1L,
            null,
            null,
            null);

    assertThat(both).isInstanceOf(Failure.class);
  }

  @Test
  void findSlots_shouldFail_whenAServiceHasNoSpecialty() {
    var result =
        tool.findSlots(
            context, 3L, FROM, TO, null, UUID.randomUUID().toString(), null, null, null, null);

    assertThat(result).isInstanceOf(Failure.class);
  }

  @Test
  void findSlots_shouldFail_whenTheRangeIsTooLongOrBackwards() {
    assertThat(
            tool.findSlots(
                context,
                3L,
                "2026-12-01",
                "2026-12-20",
                PACKAGE.toString(),
                null,
                null,
                null,
                null,
                null))
        .isInstanceOf(Failure.class);
    assertThat(
            tool.findSlots(context, 3L, TO, FROM, PACKAGE.toString(), null, null, null, null, null))
        .isInstanceOf(Failure.class);
  }

  @Test
  void findSlots_shouldNameTheDate_whenADateIsNotWellFormed() {
    var bad =
        (Failure)
            tool.findSlots(
                context, 3L, "ngày mai", TO, PACKAGE.toString(), null, null, null, null, null);
    var missing =
        (Failure)
            tool.findSlots(
                context, 3L, FROM, null, PACKAGE.toString(), null, null, null, null, null);

    assertThat(bad.error()).contains("yyyy-MM-dd").doesNotContain("search_packages");
    assertThat(missing.error()).contains("yyyy-MM-dd");
  }

  @Test
  void findSlots_shouldNameThePackage_whenItsIdIsNotWellFormed() {
    var bad =
        (Failure)
            tool.findSlots(context, 3L, FROM, TO, "Khám tổng quát", null, null, null, null, null);

    assertThat(bad.error()).contains("search_packages").doesNotContain("yyyy-MM-dd");
  }

  @Test
  void findSlots_shouldExplainABusinessRule_insteadOfThrowing() {
    when(booking.availableToView(any(), any(), any(), any(), any(), any(), any(), any(), any()))
        .thenThrow(
            new BusinessException(
                AssistantErrorCode.ASSISTANT_UNAVAILABLE, "Bạn đang bị khoá đặt lịch online"));

    var result =
        tool.findSlots(context, 3L, FROM, TO, PACKAGE.toString(), null, null, null, null, null);

    assertThat(result).isEqualTo(new Failure("Bạn đang bị khoá đặt lịch online"));
  }

  @Test
  void showSlots_shouldIgnoreRefsTheModelMadeUp() {
    var shown = tool.showSlots(context, List.of("s1", "abc"));

    assertThat(shown.cards()).isZero();
    assertThat(shelf.shown()).isEmpty();
  }

  @Test
  void tools_shouldWorkThroughSpringAi_withoutShowingTheContextToTheModel() {
    when(doctors.name(5L)).thenReturn("Nguyễn Văn A");
    when(booking.availableToView(any(), any(), any(), any(), any(), any(), any(), any(), any()))
        .thenReturn(new PageImpl<>(List.of(availability(1, false))));
    var callbacks = ToolCallbacks.from(tool);

    var find = callback(callbacks, "find_slots");
    var show = callback(callbacks, "show_slots");
    String found =
        find.call(
            "{\"clinicId\":3,\"fromDate\":\"%s\",\"toDate\":\"%s\",\"packagePublicId\":\"%s\"}"
                .formatted(FROM, TO, PACKAGE),
            context);
    show.call("{\"refs\":[\"s1\"]}", context);

    assertThat(found).contains("s1").doesNotContain(SCHEDULE.toString());
    assertThat(shelf.shown()).hasSize(1);
    assertThat(find.getToolDefinition().inputSchema()).doesNotContain("userId", "ToolContext");
  }

  /** 2026-12-07T01:00Z is 08:00 at the clinic. */
  private void givenSlotsEveryTwentyMinutesFromEight(int count) {
    when(doctors.name(5L)).thenReturn("Nguyễn Văn A");
    when(booking.availableToView(any(), any(), any(), any(), any(), any(), any(), any(), any()))
        .thenReturn(
            new PageImpl<>(
                List.of(availability(Instant.parse("2026-12-07T01:00:00Z"), count, false))));
  }

  private static ToolCallback callback(ToolCallback[] callbacks, String name) {
    return Arrays.stream(callbacks)
        .filter(c -> c.getToolDefinition().name().equals(name))
        .findFirst()
        .orElseThrow();
  }

  private static Availability availability(int windows, boolean full) {
    return availability(Instant.EPOCH, windows, full);
  }

  private static Availability availability(Instant first, int windows, boolean full) {
    List<AvailableWindow> list =
        IntStream.range(0, windows)
            .mapToObj(
                i ->
                    new AvailableWindow(
                        SCHEDULE,
                        5L,
                        2L,
                        3L,
                        1L,
                        first.plusSeconds(i * 1200L),
                        first.plusSeconds(i * 1200L + 1200),
                        20))
            .toList();
    return new Availability(null, list, full, "v1", new BigDecimal("500000"));
  }
}

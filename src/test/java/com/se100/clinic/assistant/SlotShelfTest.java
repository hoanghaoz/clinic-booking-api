package com.se100.clinic.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import com.se100.clinic.assistant.AssistantDtos.Slot;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class SlotShelfTest {
  private final SlotShelf shelf = new SlotShelf();

  @Test
  void keep_shouldGiveEachSlotItsOwnRef() {
    assertThat(shelf.keep(slot(1))).isEqualTo("s1");
    assertThat(shelf.keep(slot(2))).isEqualTo("s2");
  }

  @Test
  void show_shouldIgnoreRefsTheServerNeverGave() {
    shelf.keep(slot(1));

    int shown = shelf.show(List.of("s99", "../s1", ""));

    assertThat(shown).isZero();
    assertThat(shelf.shown()).isEmpty();
  }

  @Test
  void show_shouldBuildTheCardFromWhatTheServerKept() {
    Slot kept = slot(1);
    String ref = shelf.keep(kept);

    shelf.show(List.of(ref));

    assertThat(shelf.shown()).containsExactly(kept);
  }

  @Test
  void show_shouldShowARepeatedRefOnce() {
    shelf.keep(slot(1));

    shelf.show(List.of("s1", "s1"));
    shelf.show(List.of("s1"));

    assertThat(shelf.shown()).hasSize(1);
  }

  @Test
  void show_shouldStopAtTheCardLimit() {
    IntStream.rangeClosed(1, 10).forEach(i -> shelf.keep(slot(i)));

    shelf.show(IntStream.rangeClosed(1, 10).mapToObj(i -> "s" + i).toList());

    assertThat(shelf.shown()).hasSize(SlotShelf.MAX_CARDS);
  }

  private static Slot slot(int minute) {
    return new Slot(
        "Bác sĩ A",
        "Cơ sở Quận 1",
        Instant.EPOCH.plusSeconds(minute * 60L),
        Instant.EPOCH.plusSeconds(minute * 60L + 1200),
        BigDecimal.TEN,
        null);
  }
}

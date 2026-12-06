package com.se100.clinic.assistant;

import com.se100.clinic.assistant.AssistantDtos.Slot;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The slots found while answering one chat request, and the ones the model chose to show.
 *
 * <p>The model only ever sees a short {@code ref}; the card the patient taps is rebuilt from what
 * the server kept here, so the model cannot write a time or an id into a card. A new shelf is made
 * for every attempt, because a provider that failed halfway must not leave slots for the next one.
 */
final class SlotShelf {
  static final int MAX_CARDS = 6;

  private final Map<String, Slot> found = new LinkedHashMap<>();
  private final Map<String, Slot> shown = new LinkedHashMap<>();

  /** Keeps the slot and returns the ref the model uses for it. */
  String keep(Slot slot) {
    String ref = "s" + (found.size() + 1);
    found.put(ref, slot);
    return ref;
  }

  /** Marks the slots to show; unknown refs and repeats are ignored. Returns how many are shown. */
  int show(List<String> refs) {
    for (String ref : refs) {
      Slot slot = found.get(ref);
      if (slot != null && shown.size() < MAX_CARDS) {
        shown.putIfAbsent(ref, slot);
      }
    }
    return shown.size();
  }

  List<Slot> shown() {
    return List.copyOf(shown.values());
  }
}

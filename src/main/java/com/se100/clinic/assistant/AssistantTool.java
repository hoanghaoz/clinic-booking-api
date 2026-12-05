package com.se100.clinic.assistant;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

/**
 * A group of read-only lookups the model may ask for. Every bean of this type is offered to it, so
 * a new group needs no change elsewhere.
 *
 * <p>The arguments are written by the model and are treated like any other input.
 */
interface AssistantTool {
  int MAX_ROWS = 50;
  int MAX_KEYWORD_LENGTH = 100;

  static PageRequest firstPage(String... sortBy) {
    return PageRequest.of(0, MAX_ROWS, Sort.by(sortBy));
  }

  /** Trimmed and bounded; {@code null} when there is nothing to search for. */
  static String keyword(String raw) {
    if (raw == null || raw.isBlank()) {
      return null;
    }
    String trimmed = raw.trim();
    return trimmed.substring(0, Math.min(trimmed.length(), MAX_KEYWORD_LENGTH));
  }
}

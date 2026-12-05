package com.se100.clinic.assistant;

import java.util.List;
import org.springframework.data.domain.Page;

/** {@code truncated} tells the model that there are more rows than it was given. */
record Rows<T>(List<T> items, boolean truncated) {
  static <T> Rows<T> of(Page<T> page) {
    return new Rows<>(page.getContent(), page.hasNext());
  }
}

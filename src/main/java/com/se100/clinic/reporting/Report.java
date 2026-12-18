package com.se100.clinic.reporting;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

public record Report(
    ReportCode code,
    String title,
    ReportFilter filters,
    Instant generatedAt,
    List<Column> columns,
    List<Map<String, Object>> rows,
    Map<String, Object> totals) {
  public enum Type {
    TEXT,
    NUMBER,
    MONEY,
    PERCENT
  }

  public record Column(String key, String label, Type type) {}

  public static Column text(String key, String label) {
    return new Column(key, label, Type.TEXT);
  }

  public static Column number(String key, String label) {
    return new Column(key, label, Type.NUMBER);
  }

  public static Column money(String key, String label) {
    return new Column(key, label, Type.MONEY);
  }

  public static Map<String, Object> row(Object... pairs) {
    Map<String, Object> row = new LinkedHashMap<>();
    for (int i = 0; i < pairs.length; i += 2) row.put((String) pairs[i], pairs[i + 1]);
    return row;
  }

  /** Percentages are not additive and therefore deliberately excluded from totals. */
  public static Map<String, Object> sums(List<Column> columns, List<Map<String, Object>> rows) {
    Map<String, Object> totals = new LinkedHashMap<>();
    for (Column column : columns) {
      if (column.type() == Type.NUMBER || column.type() == Type.MONEY) {
        BigDecimal sum =
            rows.stream()
                .map(r -> r.get(column.key()))
                .filter(Objects::nonNull)
                .map(v -> new BigDecimal(v.toString()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        totals.put(column.key(), sum);
      }
    }
    return totals;
  }
}

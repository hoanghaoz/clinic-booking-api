package com.se100.clinic.metric;

public enum MetricsJob {
  OUTBOX_WORKER,
  HOLD_EXPIRY,
  PAYMENT_QUERY,
  REFUND_SEND,
  REFUND_QUERY
}

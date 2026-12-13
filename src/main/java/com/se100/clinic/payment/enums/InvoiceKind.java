package com.se100.clinic.payment.enums;

public enum InvoiceKind {
  /** The invoice of the visit itself. */
  STANDARD,
  /** A later invoice that changes the amount of an issued STANDARD invoice. */
  ADJUSTMENT
}

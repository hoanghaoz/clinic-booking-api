package com.se100.clinic.notification.enums;

public enum NotificationType {
  APPOINTMENT_CONFIRMED(false),
  APPOINTMENT_REMINDER(false),
  APPOINTMENT_RESCHEDULED(false),
  APPOINTMENT_CANCELLED(false),
  WAITLIST_OFFER(false),
  CARD_EXPIRING(false),
  CARD_EXPIRED(false),
  MEDICAL_RESULT_READY(false),
  PRESCRIPTION_READY(false),
  PAYMENT_SUCCEEDED(false),
  REFUND_SUCCEEDED(false),
  BOOKING_RESTRICTED(false),
  BOOKING_RESTRICTION_REVOKED(false),
  COMPANY_IMPORT_COMPLETED(true),
  SYSTEM(true);

  private final boolean userMutable;

  NotificationType(boolean userMutable) {
    this.userMutable = userMutable;
  }

  /**
   * True when the user may switch this type off per channel. Types about the user's own bookings,
   * visits, payments and card are always sent; only system-level types can be muted.
   */
  public boolean isUserMutable() {
    return userMutable;
  }
}

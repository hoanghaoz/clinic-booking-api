package com.se100.clinic.examination;

import com.se100.clinic.shared.error.ErrorCode;
import org.springframework.http.HttpStatus;

/** Business error codes of the doctor's examination flow (REC-05, EXAM-01..07). */
enum ExaminationErrorCode implements ErrorCode {
  VISIT_NOT_FOUND(HttpStatus.NOT_FOUND),
  /** The visit exists but belongs to another doctor. */
  VISIT_NOT_ASSIGNED(HttpStatus.FORBIDDEN),
  /** The logged-in user has no doctor profile. */
  VISIT_DOCTOR_PROFILE_NOT_FOUND(HttpStatus.FORBIDDEN),
  /** The visit is COMPLETED or CANCELLED, so its clinical record is read-only. */
  VISIT_CLOSED(HttpStatus.CONFLICT),
  /** Someone else saved the visit after the client loaded it. */
  VISIT_VERSION_CONFLICT(HttpStatus.CONFLICT),
  INVALID_VITAL_SIGNS(HttpStatus.BAD_REQUEST),

  /**
   * The visit cannot be closed yet: an order has no result, the summary is not issued or the
   * patient still owes money (EXAM-09). The problem lists what is missing.
   */
  VISIT_NOT_READY(HttpStatus.CONFLICT),

  // ---- follow-up (EXAM-08) ----
  /** A follow-up is made for a visit that was cancelled. */
  FOLLOWUP_VISIT_CANCELLED(HttpStatus.CONFLICT),

  // ---- feedback (EXT-13) ----
  /** The visit is not COMPLETED, so it cannot be rated yet. */
  VISIT_NOT_COMPLETED(HttpStatus.CONFLICT),
  /** The visit was already rated; a rating is never edited. */
  FEEDBACK_EXISTS(HttpStatus.CONFLICT),
  /** The logged-in user cannot read the visit report. */
  REPORT_NOT_PERMITTED(HttpStatus.FORBIDDEN),

  // ---- orders (EXAM-04) ----
  ORDER_ITEM_NOT_FOUND(HttpStatus.NOT_FOUND),
  /** The catalog item was switched off, so it cannot be ordered any more. */
  ORDER_ITEM_INACTIVE(HttpStatus.CONFLICT),
  /** The visit already has an order for this item (also what a repeated submit hits). */
  ORDER_ITEM_DUPLICATED(HttpStatus.CONFLICT),
  ORDER_NOT_FOUND(HttpStatus.NOT_FOUND),
  /** The order was cancelled or deferred, so no result can be recorded for it. */
  ORDER_NOT_ACTIVE(HttpStatus.CONFLICT),

  // ---- results (EXAM-05, EXAM-06) ----
  /** The logged-in staff does not work at the clinic of the order. */
  RESULT_NOT_PERMITTED(HttpStatus.FORBIDDEN),
  /** No value, text or file was sent. */
  RESULT_EMPTY(HttpStatus.BAD_REQUEST),
  INVALID_RESULT_FILE(HttpStatus.BAD_REQUEST),
  /** A released result can only be corrected by the doctor in charge, never overwritten. */
  RESULT_RELEASED(HttpStatus.CONFLICT),
  RESULT_MISSING(HttpStatus.CONFLICT),
  /** Some orders have no verified result yet, so the summary cannot be issued. */
  RESULTS_PENDING(HttpStatus.CONFLICT),
  SUMMARY_INCOMPLETE(HttpStatus.BAD_REQUEST),
  SUMMARY_ISSUED(HttpStatus.CONFLICT),

  // ---- prescription (EXAM-07) ----
  PRESCRIPTION_ISSUED(HttpStatus.CONFLICT),
  PRESCRIPTION_EMPTY(HttpStatus.CONFLICT);

  private final HttpStatus status;

  ExaminationErrorCode(HttpStatus status) {
    this.status = status;
  }

  @Override
  public HttpStatus status() {
    return status;
  }
}

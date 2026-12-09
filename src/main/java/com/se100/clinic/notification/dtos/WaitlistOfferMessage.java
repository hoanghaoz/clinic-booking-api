package com.se100.clinic.notification.dtos;

import java.time.Instant;
import java.util.UUID;

/** Payload describing a priority waitlist offer to notify the selected patient. */
public record WaitlistOfferMessage(
    Long waitlistId,
    UUID waitlistPublicId,
    Long appointmentId,
    UUID appointmentPublicId,
    String appointmentCode,
    Long patientId,
    String clinicName,
    String doctorName,
    Instant startAt,
    Instant endAt,
    Instant offerExpiresAt) {}

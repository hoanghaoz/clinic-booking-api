package com.se100.clinic.notification.dtos;

/** A reminder carries its appointment and scheduled revision so stale deliveries can be dropped. */
public record AppointmentNotice(NotificationRequest request, Long appointmentId, Long revision) {}

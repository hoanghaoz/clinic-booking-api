package com.se100.clinic.appointment;

import com.se100.clinic.config.RabbitMQConfig;
import com.se100.clinic.employee.StaffService;
import com.se100.clinic.notification.dtos.AppointmentNotice;
import com.se100.clinic.notification.dtos.NotificationRequest;
import com.se100.clinic.notification.enums.NotificationType;
import com.se100.clinic.outbox.OutboxService;
import com.se100.clinic.patient.PatientBookingService;
import com.se100.clinic.schedule.ScheduleService;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.CommonErrorCode;
import com.se100.clinic.shared.error.ConflictException;
import com.se100.clinic.shared.error.NotFoundException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AppointmentOperations {
  private final JdbcClient db;
  private final ScheduleService schedules;
  private final AppointmentBookingService booking;
  private final StaffService staff;
  private final PatientBookingService patients;
  private final OutboxService outbox;
  private final Clock clock;

  record DeferredOrder(UUID publicId, String itemName, String reason) {}

  record AffectedAppointment(UUID publicId, String code, Instant startAt, String status) {}

  record Leave(Long clinicId, String reason, List<AffectedAppointment> appointments) {}

  record LeaveSchedule(
      UUID publicId, String doctorName, Instant startAt, Instant endAt, String reason) {}

  private record MakeupOrigin(
      Long id,
      Long patientId,
      Long scheduleId,
      Instant startAt,
      String preparation,
      String status) {}

  @Transactional(readOnly = true)
  List<DeferredOrder> deferred(Long user, UUID appointment) {
    Long schedule =
        db.sql("select schedule_id from appointments where public_id = :id")
            .param("id", appointment)
            .query(Long.class)
            .optional()
            .orElseThrow(AppointmentOperations::notFound);
    requireClinic(user, schedules.getById(schedule).clinicId(), false);
    return db.sql(
            """
        select mo.public_id, mo.item_name_snapshot, mo.deferred_reason
        from medical_orders mo join medical_visits v on v.id = mo.visit_id
        join appointments a on a.id = v.appointment_id
        where a.public_id = :id and mo.status = 'DEFERRED'
          and not exists (select 1 from appointments b where b.makeup_order_id = mo.id
            and b.status not in ('CANCELLED', 'EXPIRED', 'NO_SHOW'))
        order by mo.id
        """)
        .param("id", appointment)
        .query(
            (rs, row) ->
                new DeferredOrder(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3)))
        .list();
  }

  @Transactional
  BookingDtos.Ticket makeup(Long user, UUID order, UUID schedule, Instant start) {
    var origin =
        db.sql(
                """
        select mo.id, a.patient_id, a.schedule_id, a.start_at, mo.instruction_snapshot, mo.status
        from medical_orders mo join medical_visits v on v.id = mo.visit_id
        join appointments a on a.id = v.appointment_id
        where mo.public_id = :id for update of mo
        """)
            .param("id", order)
            .query(
                (rs, row) ->
                    new MakeupOrigin(
                        rs.getLong(1),
                        rs.getLong(2),
                        rs.getLong(3),
                        rs.getObject(4, OffsetDateTime.class).toInstant(),
                        rs.getString(5),
                        rs.getString(6)))
            .optional()
            .orElseThrow(AppointmentOperations::notFound);
    var original = schedules.getById(origin.scheduleId());
    Long employee = requireClinic(user, original.clinicId(), false);
    if (!origin.status().equals("DEFERRED")
        || db.sql(
                """
        select exists (select 1 from appointments where makeup_order_id = :id
          and status not in ('CANCELLED', 'EXPIRED', 'NO_SHOW'))
        """)
            .param("id", origin.id())
            .query(Boolean.class)
            .single()) {
      throw conflict("Hạng mục phải đang hoãn và chưa có lịch bù còn hiệu lực");
    }
    patients.lockForPatient(origin.patientId()).orElseThrow(AppointmentOperations::notFound);
    var target = schedules.lockForBooking(schedule);
    requireClinic(user, target.schedule().clinicId(), false);
    LocalDate date = start.atZone(clock.getZone()).toLocalDate();
    if (!date.equals(target.schedule().workDate())
        || !date.isAfter(origin.startAt().atZone(clock.getZone()).toLocalDate())
        || !start.isAfter(clock.instant())
        || !original.specialtyId().equals(target.schedule().specialtyId())) {
      throw conflict("Lịch bù phải ở ngày sau lượt gốc và thuộc cùng chuyên khoa");
    }
    return booking.bookMakeup(
        origin.patientId(), origin.id(), employee, target, start, origin.preparation());
  }

  @Transactional(readOnly = true)
  List<LeaveSchedule> leaveSchedules(Long user, boolean admin, Long clinic, LocalDate date) {
    requireClinic(user, clinic, admin);
    return db.sql(
            """
        select s.public_id, d.name, s.start_at, s.end_at, s.unexpected_leave_reason
        from doctor_schedules s join rooms r on r.id = s.room_id join doctors d on d.id = s.doctor_id
        where r.clinic_id = :clinic and s.work_date = :date and s.status <> 'CANCELLED'
        order by s.start_at, d.name, s.id
        """)
        .param("clinic", clinic)
        .param("date", date)
        .query(
            (rs, row) ->
                new LeaveSchedule(
                    rs.getObject(1, UUID.class),
                    rs.getString(2),
                    rs.getObject(3, OffsetDateTime.class).toInstant(),
                    rs.getObject(4, OffsetDateTime.class).toInstant(),
                    rs.getString(5)))
        .list();
  }

  @Transactional
  Leave markLeave(Long user, boolean admin, UUID id, String reason) {
    Long schedule = scheduleId(id);
    schedules.lockForBookingChange(schedule);
    var info = schedules.getById(schedule);
    requireClinic(user, info.clinicId(), admin);
    if (leaveReason(schedule) != null) return leave(user, admin, id);
    if (!info.endAt().isAfter(clock.instant())) throw conflict("Ca đã kết thúc");
    var havingCheckedIn =
        db.sql(
                """
        select status from appointments where schedule_id = :schedule
          and status in ('CONFIRMED', 'HELD', 'CHECKED_IN', 'COMPLETED')
        order by id for update
        """)
            .param("schedule", schedule)
            .query(String.class)
            .list();
    if (havingCheckedIn.contains("CHECKED_IN") || havingCheckedIn.contains("COMPLETED")) {
      throw conflict("Ca đã có bệnh nhân được tiếp nhận");
    }
    schedules.markUnexpectedLeave(schedule, reason.strip());
    return leave(user, admin, id);
  }

  @Transactional(readOnly = true)
  Leave leave(Long user, boolean admin, UUID id) {
    Long schedule = scheduleId(id);
    Long clinic = schedules.getById(schedule).clinicId();
    requireClinic(user, clinic, admin);
    return new Leave(
        clinic,
        leaveReason(schedule),
        db.sql(
                """
        select public_id, code, start_at, status from appointments where schedule_id = :schedule
          and (status = 'CONFIRMED' or (status = 'HELD' and hold_expires_at > now()))
        order by start_at, id
        """)
            .param("schedule", schedule)
            .query(
                (rs, row) ->
                    new AffectedAppointment(
                        rs.getObject(1, UUID.class), rs.getString(2),
                        rs.getObject(3, OffsetDateTime.class).toInstant(), rs.getString(4)))
            .list());
  }

  void requireMakeupDate(Long order, Instant start) {
    LocalDate original =
        db.sql(
                """
        select a.start_at from medical_orders mo join medical_visits v on v.id = mo.visit_id
        join appointments a on a.id = v.appointment_id where mo.id = :order
        """)
            .param("order", order)
            .query(OffsetDateTime.class)
            .single()
            .atZoneSameInstant(clock.getZone())
            .toLocalDate();
    if (!start.atZone(clock.getZone()).toLocalDate().isAfter(original)) {
      throw conflict("Lịch bù phải ở ngày sau lượt khám gốc");
    }
  }

  String leaveReason(Long schedule) {
    return db
        .sql("select unexpected_leave_reason from doctor_schedules where id = :id")
        .param("id", schedule)
        .query((rs, row) -> rs.getString(1))
        .list()
        .stream()
        .filter(java.util.Objects::nonNull)
        .findFirst()
        .orElse(null);
  }

  void notifyLeaveChange(Appointment a, AppointmentHistory history, String reason) {
    boolean cancelled =
        a.getStatus() == com.se100.clinic.appointment.enums.AppointmentStatus.CANCELLED;
    var type =
        cancelled
            ? NotificationType.APPOINTMENT_CANCELLED
            : NotificationType.APPOINTMENT_RESCHEDULED;
    var title = cancelled ? "Hủy lịch do bác sĩ nghỉ" : "Chuyển lịch do bác sĩ nghỉ";
    String schedule =
        cancelled
            ? " Tạm ứng đã thu được hoàn 100%."
            : " Giờ khám mới: " + dateTime(a.getStartAt()) + ".";
    queue(
        NotificationRequest.forAllChannels(
            type,
            a.getPatientId(),
            title,
            "Lịch " + a.getCode() + ". Lý do: " + reason + "." + schedule,
            "doctor-leave:" + history.getId()),
        null,
        null);
  }

  void queue(NotificationRequest request, Long appointmentId, Long revision) {
    outbox.createOutboxMessage(
        new AppointmentNotice(request, appointmentId, revision),
        RabbitMQConfig.EXCHANGE,
        RabbitMQConfig.APPOINTMENT_NOTICE_ROUTING_KEY);
  }

  String dateTime(Instant instant) {
    return DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy")
        .withZone(clock.getZone())
        .format(instant);
  }

  private Long scheduleId(UUID id) {
    return db.sql("select id from doctor_schedules where public_id = :id")
        .param("id", id)
        .query(Long.class)
        .optional()
        .orElseThrow(AppointmentOperations::notFound);
  }

  private Long requireClinic(Long user, Long clinic, boolean admin) {
    if (admin) return null;
    var employee = staff.findWorkingStaffIdByUserId(user);
    if (employee.isPresent()
        && db.sql(
                """
        select exists (select 1 from clinic_staffs where clinic_id = :clinic and staff_id = :staff)
        """)
            .param("clinic", clinic)
            .param("staff", employee.get())
            .query(Boolean.class)
            .single()) {
      return employee.get();
    }
    throw new BusinessException(
        CommonErrorCode.FORBIDDEN, "Bạn không được phân công tại cơ sở này");
  }

  private static ConflictException conflict(String message) {
    return new ConflictException(ReservationErrorCode.APPOINTMENT_NOT_BOOKABLE, message);
  }

  private static NotFoundException notFound() {
    return new NotFoundException(CommonErrorCode.NOT_FOUND, "Không tìm thấy lịch hoặc hạng mục");
  }
}

package com.se100.clinic.appointment;

import com.se100.clinic.config.RabbitMQConfig;
import com.se100.clinic.notification.NotificationDispatcher;
import com.se100.clinic.notification.dtos.AppointmentNotice;
import com.se100.clinic.notification.dtos.NotificationRequest;
import com.se100.clinic.notification.enums.NotificationType;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
class AppointmentReminderJob {
  private final JdbcClient db;
  private final AppointmentOperations operations;
  private final NotificationDispatcher notifications;

  private static final String SCHEDULE_REVISION =
      """
      left join lateral (
        select id, created_at from appointment_histories
        where appointment_id = a.id and action in ('RESCHEDULED', 'CONFIRMED')
        order by id desc limit 1
      ) h on true
      """;

  private record Reminder(
      Long id, Long patient, String code, Instant start, Long revision, int hours) {}

  @Scheduled(fixedDelayString = "${app.appointment.reminder-poll-ms:60000}")
  @Transactional
  void enqueue() {
    List<Reminder> due =
        db.sql(
                """
        select a.id, a.patient_id, a.code, a.start_at, coalesce(h.id, 0) as revision, m.hours
        from appointments a
        join doctor_schedules s on s.id = a.schedule_id
        """
                    + SCHEDULE_REVISION
                    + """
        cross join lateral (select case when a.start_at <= now() + interval '2 hours' then 2 else 24 end as hours) m
        where a.status = 'CONFIRMED' and s.unexpected_leave_reason is null
          and a.start_at > now() and a.start_at <= now() + interval '24 hours'
          and coalesce(h.created_at, a.created_at) <= a.start_at - m.hours * interval '1 hour'
          and not exists (select 1 from appointment_reminder_milestones r
            where r.appointment_id = a.id and r.schedule_revision = coalesce(h.id, 0)
              and r.hours_before = m.hours)
        order by a.start_at, a.id limit 100
        """)
            .query(
                (rs, row) ->
                    new Reminder(
                        rs.getLong(1),
                        rs.getLong(2),
                        rs.getString(3),
                        rs.getObject(4, OffsetDateTime.class).toInstant(),
                        rs.getLong(5),
                        rs.getInt(6)))
            .list();
    for (Reminder reminder : due) {
      int inserted =
          db.sql(
                  """
          insert into appointment_reminder_milestones values (:id, :revision, :hours)
          on conflict do nothing
          """)
              .param("id", reminder.id())
              .param("revision", reminder.revision())
              .param("hours", reminder.hours())
              .update();
      if (inserted == 1) {
        operations.queue(
            NotificationRequest.forAllChannels(
                NotificationType.APPOINTMENT_REMINDER,
                reminder.patient(),
                "Nhắc lịch khám",
                "Lịch "
                    + reminder.code()
                    + " vào "
                    + operations.dateTime(reminder.start())
                    + ". Mở Lịch hẹn của tôi để xác nhận sẽ đến.",
                reminder.id() + ":" + reminder.revision() + ":" + reminder.hours()),
            reminder.id(),
            reminder.revision());
      }
    }
  }

  @RabbitListener(queues = RabbitMQConfig.APPOINTMENT_NOTICE_QUEUE)
  void deliver(AppointmentNotice notice) {
    if (notice.appointmentId() != null
        && !db.sql(
                """
        select exists (
          select 1 from appointments a join doctor_schedules s on s.id = a.schedule_id
        """
                    + SCHEDULE_REVISION
                    + """
          where a.id = :id and coalesce(h.id, 0) = :revision
            and a.status = 'CONFIRMED' and a.start_at > now()
            and s.unexpected_leave_reason is null
        )
        """)
            .param("id", notice.appointmentId())
            .param("revision", notice.revision())
            .query(Boolean.class)
            .single()) return;
    notifications.dispatch(notice.request());
  }
}

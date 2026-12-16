alter table appointments add column attendance_confirmed_at timestamptz;
alter table doctor_schedules add column unexpected_leave_reason text;

create unique index uq_appointments_active_makeup_order
  on appointments (makeup_order_id)
  where makeup_order_id is not null and status not in ('CANCELLED', 'EXPIRED', 'NO_SHOW');

create table appointment_reminder_milestones (
  appointment_id bigint not null references appointments (id),
  schedule_revision bigint not null,
  hours_before integer not null check (hours_before in (2, 24)),
  primary key (appointment_id, schedule_revision, hours_before)
);

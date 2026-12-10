-- Module: appointment (WAIT-01, WAIT-02, WAIT-03)
-- Add public UUID identifier, product/window integrity checks, active duplicate guard,
-- and queue/expiry indexes on appointment_waitlists. Existing migrations remain immutable.

alter table appointment_waitlists
  add column public_id uuid not null default gen_random_uuid();

alter table appointment_waitlists
  add constraint uk_appointment_waitlists_public_id unique (public_id);

alter table appointment_waitlists
  add constraint ck_appointment_waitlists_product
    check ((package_version_id is not null) <> (service_id is not null));

alter table appointment_waitlists
  add constraint ck_appointment_waitlists_window
    check (requested_end_at > requested_start_at);

alter table appointment_waitlists
  add constraint ck_appointment_waitlists_priority
    check (priority between 0 and 1000);

create unique index uk_appointment_waitlists_active_entry
  on appointment_waitlists (
    patient_id,
    schedule_id,
    coalesce(package_version_id, 0),
    coalesce(service_id, 0),
    requested_start_at,
    requested_end_at
  )
  where status in ('WAITING', 'OFFERED');

create index idx_appointment_waitlists_match_queue
  on appointment_waitlists (schedule_id, priority desc, created_at asc, id asc)
  where status = 'WAITING';

create index idx_appointment_waitlists_status_expires
  on appointment_waitlists (offer_expires_at, id)
  where status = 'OFFERED';

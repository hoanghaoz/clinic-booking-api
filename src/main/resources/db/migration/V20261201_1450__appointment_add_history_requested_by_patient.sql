-- Module: appointment
-- Set when staff enter a cancellation the patient asked for. The patient's notice period and refund
-- share then apply, as when the patient cancels online.
alter table appointment_histories
  add column requested_by_patient boolean not null default false;

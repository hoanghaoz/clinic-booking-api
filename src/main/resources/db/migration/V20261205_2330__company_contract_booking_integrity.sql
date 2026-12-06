-- CORP-01/02/03 and PAT-06. Existing migrations remain immutable.
alter table corporate_contracts add constraint ck_corporate_contract_dates check (ends_on >= starts_on);
alter table corporate_contracts add constraint ck_corporate_contract_priority check (booking_priority between 0 and 1000);
alter table contract_packages add constraint ck_contract_package_amounts
  check (agreed_price >= 0 and deposit_required >= 0 and deposit_required <= agreed_price);
alter table contract_packages add constraint ck_contract_package_capacity
  check (max_participants is null or max_participants > 0);
alter table appointments add column booking_priority integer not null default 0;
alter table appointments add constraint ck_appointment_booking_priority check (booking_priority between 0 and 1000);
create unique index uq_appointments_contract_member_booking on appointments (contract_member_id)
  where contract_member_id is not null and status not in ('CANCELLED', 'EXPIRED');

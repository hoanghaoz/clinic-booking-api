-- Module: payment
-- Money recorded by hand can be wrong. It is cancelled, never deleted, and both acts name an account.

alter table payments
  add column recorded_by_user_id bigint,
  add column cancelled_at timestamptz,
  add column cancelled_by_user_id bigint,
  add column cancel_reason text;

alter table payments
  add constraint fk_payments_recorded_by_user_id
  foreign key (recorded_by_user_id) references users (id);

alter table payments
  add constraint fk_payments_cancelled_by_user_id
  foreign key (cancelled_by_user_id) references users (id);

-- A cancellation by hand is recorded whole or not at all.
alter table payments
  add constraint ck_payments_cancellation check (
    (cancelled_at is null) = (cancelled_by_user_id is null)
    and (cancelled_at is null) = (cancel_reason is null)
  );

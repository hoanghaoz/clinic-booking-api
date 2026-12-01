-- Module: payment
-- State the VNPAY integration needs: what was sent for each payment attempt, and the claims and
-- schedules of the query and refund jobs.

alter table payments
  add column vnp_create_date varchar(14),
  add column expires_at timestamptz,
  add column provider_transaction_no varchar(20),
  add column provider_response_code varchar(10),
  add column query_attempts integer not null default 0,
  add column next_query_at timestamptz;

-- A VNPAY payment can only be queried or refunded with the reference and the exact create date sent.
alter table payments
  add constraint ck_payments_vnpay_request check (
    provider is distinct from 'VNPAY'
    or (
      provider_reference is not null
      and vnp_create_date is not null
      and vnp_create_date ~ '^[0-9]{14}$'
    )
  );

create index idx_payments_next_query on payments (next_query_at)
  where provider = 'VNPAY' and status = 'PENDING';

alter table refunds
  add column requested_at timestamptz,
  add column request_attempts integer not null default 0,
  add column next_attempt_at timestamptz,
  add column query_attempts integer not null default 0,
  add column next_query_at timestamptz,
  add column failure_note varchar(255);

-- One payment never has two refunds that are waiting or done: the money cannot be returned twice.
create unique index uq_refunds_one_open_per_payment on refunds (payment_id)
  where status in ('PENDING', 'SUCCEEDED');

-- Refunds still to be sent, and refunds already sent whose outcome is still to be asked.
create index idx_refunds_unsent on refunds (next_attempt_at)
  where status = 'PENDING' and requested_at is null;

create index idx_refunds_next_query on refunds (next_query_at)
  where status = 'PENDING' and requested_at is not null;

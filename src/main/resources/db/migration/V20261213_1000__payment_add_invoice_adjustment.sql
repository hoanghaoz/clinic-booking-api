-- Module: payment
-- An invoice that has been issued is never edited. A change after issuing is a new invoice of kind
-- ADJUSTMENT that points at the invoice it adjusts.

alter table invoices
  add column kind varchar(255) not null default 'STANDARD'
    check (kind in ('STANDARD', 'ADJUSTMENT')),
  add column adjusts_invoice_id bigint;

alter table invoices
  add constraint fk_invoices_adjusts_invoice_id
  foreign key (adjusts_invoice_id) references invoices (id);

-- Only an adjustment names an invoice, and an invoice never adjusts itself.
alter table invoices
  add constraint ck_invoices_adjustment_target check (
    (kind = 'ADJUSTMENT') = (adjusts_invoice_id is not null)
    and adjusts_invoice_id is distinct from id
  );

-- An issued invoice always says when it was issued.
alter table invoices
  add constraint ck_invoices_issued_at check (status <> 'ISSUED' or issued_at is not null);

create index idx_invoices_adjusts_invoice_id on invoices (adjusts_invoice_id);

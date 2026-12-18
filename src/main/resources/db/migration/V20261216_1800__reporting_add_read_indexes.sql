-- Read-only Sprint 5 reporting: successful movements are filtered by their own event date.
create index idx_payments_reporting_paid on payments (paid_at, invoice_id) where status = 'SUCCEEDED';
create index idx_refunds_reporting_refunded on refunds (refunded_at, payment_id) where status = 'SUCCEEDED';
create index idx_medical_visits_reporting_completed on medical_visits (appointment_id, completed_at) where status = 'COMPLETED';

-- Keeps what a result said before a doctor corrected it after release (EXAM-05).
alter table medical_orders add column result_history jsonb;

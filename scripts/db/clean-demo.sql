-- Remove local demo/business data while preserving users, doctors, staff profiles, and shifts.
-- Clear refresh tokens and clinic assignments too; users must log in again and staff must be
-- assigned to clinics again after the new demo facilities are seeded.

\set ON_ERROR_STOP on

begin;

truncate table
  refresh_tokens,
  clinics, rooms, clinic_staffs,
  specialties, doctor_specialities,
  medical_items, medical_services, medical_service_items, medical_packages,
  package_specialities, package_versions, package_version_items,
  patients, patient_medical_histories,
  doctor_schedules, doctor_schedule_slots,
  appointments, appointment_slots, appointment_histories, appointment_waitlists,
  appointment_reminder_milestones,
  medical_visits, medical_orders, visit_feedbacks,
  companies, company_users, corporate_contracts, contract_packages, contract_members,
  invoices, invoice_items, payments, refunds,
  notifications, notification_preferences, patient_violations, outbox_messages
restart identity;

commit;

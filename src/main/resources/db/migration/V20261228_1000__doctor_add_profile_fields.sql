-- Module: doctor
-- Public profile shown to patients. Both are optional; `experience` already exists.

alter table doctors
  add column bio text,
  add column photo_url text;

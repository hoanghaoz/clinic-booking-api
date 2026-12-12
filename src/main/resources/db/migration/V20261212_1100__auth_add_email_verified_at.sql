-- Null means the owner has not proved they control the email yet; login is blocked until then.
alter table users add column email_verified_at timestamptz;

-- Accounts that exist today (including seeded and admin-provisioned ones) keep working.
update users set email_verified_at = now();

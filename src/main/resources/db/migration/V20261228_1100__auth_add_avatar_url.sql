-- Module: auth
-- One photo per account, shared by every role. A doctor's public card shows the photo of the
-- doctor's account, so photos already uploaded to a doctor profile move over.

alter table users add column avatar_url text;

update users u
  set avatar_url = d.photo_url
  from doctors d
  where d.user_id = u.id and d.photo_url is not null;

alter table doctors drop column photo_url;

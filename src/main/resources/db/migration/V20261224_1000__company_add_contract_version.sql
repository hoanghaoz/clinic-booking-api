-- Optimistic lock: PUT replaces the whole contract, so a stale form must not overwrite newer data.
alter table corporate_contracts add column version bigint not null default 0;

-- Emergency ("break-glass") access to a restricted record (ADR-116, plan §6.5): who opened what, why,
-- until when, and what a colleague made of it afterwards. Never deleted.
create table platform.emergency_access (
  id            uuid primary key,
  tenant_id     uuid not null references platform.tenant (id),
  site_id       uuid not null,
  opened_by     uuid not null,
  -- What was opened: a kind of record, and its ID in the module that owns it.
  record_kind   text not null,
  record_id     uuid not null,
  -- The visit's number, so the reviewer knows which record it was. Never a name or a value.
  visit_number  text not null,
  reason        text not null,
  opened_at     timestamptz not null,
  expires_at    timestamptz not null,
  reviewed_at   timestamptz,
  reviewed_by   uuid,
  justified     boolean,
  review_note   text,
  constraint emergency_access_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  constraint emergency_access_kind_known check (record_kind in ('report', 'test-result')),
  constraint emergency_access_visit_number_length check (length(visit_number) between 1 and 40),
  constraint emergency_access_reason_length check (length(reason) between 10 and 500),
  constraint emergency_access_short check (expires_at > opened_at and expires_at <= opened_at + interval '4 hours'),
  constraint emergency_access_note_length check (length(review_note) between 1 and 500),
  constraint emergency_access_reviewed_whole check (num_nulls(reviewed_at, reviewed_by, justified, review_note) in (0, 4)),
  constraint emergency_access_reviewed_by_another check (reviewed_by <> opened_by)
);

create index emergency_access_open on platform.emergency_access (tenant_id, opened_by, record_kind, record_id, expires_at);
create index emergency_access_listed on platform.emergency_access (tenant_id, opened_at desc);

select platform.enable_tenant_isolation('platform.emergency_access');

-- An access changes only by its review.
revoke update on platform.emergency_access from labos_app;
grant update (reviewed_at, reviewed_by, justified, review_note) on platform.emergency_access to labos_app;

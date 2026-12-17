-- Fast user switching on shared PCs (ADR-060, REQ-SEC-009, implementation guide §8.3).

-- A PC the lab admin enrolled as shared. The PC holds the token in its LABOS_DEVICE cookie; only a
-- SHA-256 of it is kept here, and enrolling again replaces it. A retired PC opens nothing.
create table platform.shared_device (
  id          uuid primary key,
  tenant_id   uuid not null references platform.tenant (id),
  site_id     uuid not null,
  name        text not null,
  token_hash  text not null,
  enrolled_at timestamptz not null,
  enrolled_by uuid,
  retired_at  timestamptz,
  retired_by  uuid,
  constraint shared_device_tenant_id_key unique (tenant_id, id),
  constraint shared_device_token_hash_key unique (token_hash),
  constraint shared_device_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  constraint shared_device_name_length check (char_length(name) between 1 and 60),
  constraint shared_device_token_hash_format check (token_hash ~ '^[0-9a-f]{64}$'),
  constraint shared_device_retired_by_when_retired check (retired_at is not null or retired_by is null),
  constraint shared_device_retired_after check (retired_at is null or retired_at >= enrolled_at)
);
select platform.enable_tenant_isolation('platform.shared_device');

create index shared_device_listed_idx on platform.shared_device (tenant_id, enrolled_at) where retired_at is null;

-- A staff member's shift on a shared PC: from a full sign-in there until that sign-in's session
-- would end, they switch back with their PIN, kept as an Argon2id hash. Five wrong PINs lock it
-- until they sign in fully and set one again, which replaces the shift.
create table platform.device_shift (
  id              uuid primary key,
  tenant_id       uuid not null references platform.tenant (id),
  device_id       uuid not null,
  user_id         uuid not null,
  pin_hash        text not null,
  signed_in_at    timestamptz not null,
  ends_at         timestamptz not null,
  failed_attempts integer not null default 0,
  locked_at       timestamptz,
  ended_at        timestamptz,
  constraint device_shift_tenant_id_key unique (tenant_id, id),
  constraint device_shift_device_fk foreign key (tenant_id, device_id) references platform.shared_device (tenant_id, id),
  constraint device_shift_user_fk foreign key (tenant_id, user_id) references platform.app_user (tenant_id, id),
  constraint device_shift_pin_hash_format check (pin_hash like '$argon2id$%'),
  constraint device_shift_ends_after check (ends_at > signed_in_at),
  constraint device_shift_failed_attempts_range check (failed_attempts between 0 and 5),
  constraint device_shift_locked_at_five check ((locked_at is not null) = (failed_attempts = 5))
);
select platform.enable_tenant_isolation('platform.device_shift');

-- One open shift per person per PC.
create unique index device_shift_one_open on platform.device_shift (tenant_id, device_id, user_id) where ended_at is null;

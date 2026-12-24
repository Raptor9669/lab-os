-- Registration of laboratory technologists with the allied and healthcare council, and the training
-- they do to keep it (ADR-117, plan §4.3: NCAHP Act, 2021).

-- One registration a staff member. It changes with the account's version, as the profile does.
create table platform.ncahp_registration (
  tenant_id   uuid not null references platform.tenant (id),
  user_id     uuid not null,
  number      text not null,
  valid_until date not null,
  updated_at  timestamptz not null,
  updated_by  uuid,
  constraint ncahp_registration_pkey primary key (tenant_id, user_id),
  constraint ncahp_registration_user_fk foreign key (tenant_id, user_id) references platform.app_user (tenant_id, id),
  constraint ncahp_registration_number_format check (number ~ '^[A-Za-z0-9][A-Za-z0-9 ./-]{0,39}$')
);

-- Training done, as its certificate says. A wrong entry is struck out with a reason, never changed.
create table platform.staff_training (
  id            uuid primary key,
  tenant_id     uuid not null references platform.tenant (id),
  user_id       uuid not null,
  title         text not null,
  provider      text not null,
  completed_on  date not null,
  minutes       integer not null,
  recorded_at   timestamptz not null,
  recorded_by   uuid not null,
  struck_at     timestamptz,
  struck_by     uuid,
  struck_reason text,
  constraint staff_training_user_fk foreign key (tenant_id, user_id) references platform.app_user (tenant_id, id),
  constraint staff_training_title_length check (length(title) between 1 and 200),
  constraint staff_training_provider_length check (length(provider) between 1 and 200),
  constraint staff_training_minutes_range check (minutes between 15 and 6000),
  constraint staff_training_struck_reason_length check (length(struck_reason) between 1 and 500),
  constraint staff_training_struck_whole check (num_nulls(struck_at, struck_by, struck_reason) in (0, 3))
);

create index staff_training_listed on platform.staff_training (tenant_id, user_id, completed_on desc);

select platform.enable_tenant_isolation('platform.ncahp_registration');
select platform.enable_tenant_isolation('platform.staff_training');
revoke update on platform.staff_training from labos_app;
grant update (struck_at, struck_by, struck_reason) on platform.staff_training to labos_app;

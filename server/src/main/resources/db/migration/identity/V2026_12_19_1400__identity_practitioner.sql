-- Practitioners (ADR-018, ADR-057, REQ-IDEN-011): the lab's index of referring doctors, each anchored
-- on where they are registered and their number there, and their HPR ID when known, never on a name
-- alone. Nothing here records money owed to a practitioner (plan §4.3).

create table identity.practitioner (
  id                  uuid primary key,
  tenant_id           uuid not null references platform.tenant (id),
  -- The name as on the slip, without a title; its script and normalised forms, as a patient's.
  full_name           text not null,
  name_script         text not null,
  name_latin          text not null,
  name_key            text not null,
  qualification       text,
  -- The register: medical, dental, AYUSH or homoeopathy; and its state, ISO 3166-2:IN, or IN for a
  -- national commission's.
  register_kind       text not null,
  register_state      text not null,
  -- In capitals without spaces; byte order, so a prefix is a contiguous range.
  registration_number text collate "C" not null,
  hpr_id              text,
  created_at          timestamptz not null,
  created_by          uuid,
  constraint practitioner_tenant_id_key unique (tenant_id, id),
  constraint practitioner_registration_key unique (tenant_id, register_kind, register_state, registration_number),
  constraint practitioner_name_length check (char_length(full_name) between 1 and 100),
  constraint practitioner_name_script_format check (name_script ~ '^[A-Z][a-z]{3}$'),
  constraint practitioner_qualification_length check (char_length(qualification) between 1 and 60),
  constraint practitioner_register_kind_known check (register_kind in ('medical', 'dental', 'ayush', 'homoeopathy')),
  constraint practitioner_register_state_format check (register_state ~ '^IN(-[A-Z]{2})?$'),
  constraint practitioner_registration_number_format check (registration_number ~ '^[A-Z0-9][A-Z0-9/.-]{0,29}$'),
  constraint practitioner_hpr_id_format check (hpr_id ~ '^[0-9]{14}$')
);
select platform.enable_tenant_isolation('identity.practitioner');

create unique index practitioner_hpr_id_key on identity.practitioner (tenant_id, hpr_id) where hpr_id is not null;
create index practitioner_registration_number_idx on identity.practitioner (tenant_id, registration_number);

-- Each word form of a practitioner's name, found by prefix as patients' are.
create table identity.practitioner_name_token (
  tenant_id       uuid not null references platform.tenant (id),
  token           text collate "C" not null,
  practitioner_id uuid not null,
  constraint practitioner_name_token_pkey primary key (tenant_id, token, practitioner_id),
  constraint practitioner_name_token_practitioner_fk foreign key (tenant_id, practitioner_id)
    references identity.practitioner (tenant_id, id),
  constraint practitioner_name_token_format check (token ~ '^[a-z]+$')
);
select platform.enable_tenant_isolation('identity.practitioner_name_token');

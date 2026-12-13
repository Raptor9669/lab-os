-- Patients (implementation guide §22.7, plan §11 "Identity").
--
-- The name is kept as entered, with its script (ISO 15924) and a normalised Latin form. name_key
-- folds Indian spelling variants, so that the same name typed in Latin or Devanagari compares
-- alike; changing the folding means recomputing name_key and the name tokens in a migration.
-- Birth dates carry their precision, because many patients know only their age. The mobile
-- number is never a key: one number often covers a whole family.

-- Patient IDs people read (guide §6.4): P00012345, per tenant, never reused. The counter row is
-- locked by the registering transaction, so two registrations never get the same number.
create table identity.patient_number_series (
  tenant_id  uuid primary key references platform.tenant (id),
  next_value bigint not null,
  constraint patient_number_series_next_value_positive check (next_value > 0)
);
select platform.enable_tenant_isolation('identity.patient_number_series');

create table identity.patient (
  id                   uuid primary key,
  tenant_id            uuid not null references platform.tenant (id),
  patient_number       text not null,
  full_name            text not null,
  name_script          text not null,
  name_latin           text not null,
  name_key             text not null,
  sex                  text not null,
  birth_date           date not null,
  birth_date_precision text not null,
  address_line         text,
  pincode              text,
  -- Kept as long as the patient's reports; the retention engine sets retain_until from them.
  retention_class      text not null,
  retain_until         date,
  version              integer not null,
  created_at           timestamptz not null,
  created_by           uuid,
  updated_at           timestamptz not null,
  updated_by           uuid,
  constraint patient_tenant_id_key unique (tenant_id, id),
  constraint patient_number_key unique (tenant_id, patient_number),
  constraint patient_number_format check (patient_number ~ '^P[0-9]{8,}$'),
  constraint patient_name_script_format check (name_script ~ '^[A-Z][a-z]{3}$'),
  constraint patient_sex_known check (sex in ('female', 'male', 'other')),
  constraint patient_birth_date_precision_known check (birth_date_precision in ('exact', 'year', 'estimated')),
  constraint patient_pincode_format check (pincode ~ '^[1-9][0-9]{5}$'),
  constraint patient_version_positive check (version > 0)
);
select platform.enable_tenant_isolation('identity.patient');

-- The blocking keys for matching (guide §22.7): sex and birth date, with or without the pincode.
create index patient_sex_birth_date_idx on identity.patient (tenant_id, sex, birth_date);
create index patient_pincode_idx on identity.patient (tenant_id, pincode, sex, birth_date) where pincode is not null;

-- Each word of a patient's name_key, for name search and as a blocking key for matching. Search
-- finds a word by its prefix with a range on this index: B-tree comparisons are leakproof, so they
-- stay index conditions under row-level security, where pg_trgm's operators can't (see the
-- extensions migration). Byte order ("C") makes a prefix a contiguous range.
create table identity.patient_name_token (
  tenant_id  uuid not null references platform.tenant (id),
  token      text collate "C" not null,
  patient_id uuid not null,
  constraint patient_name_token_pkey primary key (tenant_id, token, patient_id),
  constraint patient_name_token_patient_fk foreign key (tenant_id, patient_id) references identity.patient (tenant_id, id),
  constraint patient_name_token_format check (token ~ '^[a-z]+$')
);
select platform.enable_tenant_isolation('identity.patient_name_token');

-- Contact numbers, each with its relationship to the patient: a parent's number for a child, a
-- son's for an elderly parent.
create table identity.patient_contact (
  id           uuid primary key,
  tenant_id    uuid not null references platform.tenant (id),
  patient_id   uuid not null,
  position     smallint not null,
  mobile       text not null,
  relationship text not null,
  constraint patient_contact_patient_fk foreign key (tenant_id, patient_id) references identity.patient (tenant_id, id),
  constraint patient_contact_position_key unique (tenant_id, patient_id, position),
  constraint patient_contact_position_range check (position between 1 and 5),
  constraint patient_contact_mobile_format check (mobile ~ '^[6-9][0-9]{9}$'),
  constraint patient_contact_relationship_known
    check (relationship in ('self', 'parent', 'spouse', 'child', 'sibling', 'guardian', 'relative', 'other'))
);
select platform.enable_tenant_isolation('identity.patient_contact');

create index patient_contact_mobile_idx on identity.patient_contact (tenant_id, mobile);

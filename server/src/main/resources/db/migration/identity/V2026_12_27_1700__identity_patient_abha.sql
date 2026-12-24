-- The patient's ABHA number and address, their national health account (implementation guide §22.7,
-- ADR-119), if they give them: kept as given, not yet checked with ABDM. The number has 14 digits,
-- stored without separators; the address is in lower case. An Aadhaar number has 12 and never fits.
alter table identity.patient
  add column abha_number text,
  add column abha_address text,
  add constraint patient_abha_number_format check (abha_number ~ '^[0-9]{14}$'),
  add constraint patient_abha_address_format check (
    char_length(abha_address) <= 60 and abha_address ~ '^[a-z0-9]([a-z0-9._]*[a-z0-9])?@[a-z]{2,20}$'
  );

-- Not unique: two records of one person may both have it until they are merged, and after a merge is undone.
create index patient_abha_number_idx on identity.patient (tenant_id, abha_number) where abha_number is not null;
create index patient_abha_address_idx on identity.patient (tenant_id, abha_address) where abha_address is not null;

-- The staff registry (implementation guide §22.3, ADR-047): what the lab has recorded of a staff
-- member's professional standing. The name their medical council registers them under, which reports
-- print; their postgraduate qualifications, as a JSON array of {degree, subject}; and their council
-- registration. A change moves the staff member's account on to its next version, so the account,
-- its roles and its profile change under one optimistic lock. NCAHP registrations follow (plan §4.3).
create table platform.staff_profile (
  tenant_id           uuid not null references platform.tenant (id),
  user_id             uuid not null,
  registered_name     text not null,
  qualifications      jsonb not null,
  council             text,
  council_number      text,
  council_valid_until date,
  created_at          timestamptz not null,
  created_by          uuid,
  updated_at          timestamptz not null,
  updated_by          uuid,
  constraint staff_profile_pkey primary key (tenant_id, user_id),
  constraint staff_profile_user_fk foreign key (tenant_id, user_id) references platform.app_user (tenant_id, id),
  constraint staff_profile_registered_name_length check (char_length(registered_name) between 1 and 100),
  constraint staff_profile_qualifications_list
    check (jsonb_typeof(qualifications) = 'array' and jsonb_array_length(qualifications) <= 6),
  -- A council registration names its council and number together; a renewal date only with them.
  constraint staff_profile_council_registration
    check ((council is null) = (council_number is null) and (council is not null or council_valid_until is null)),
  constraint staff_profile_council_length check (council is null or char_length(council) between 2 and 100),
  constraint staff_profile_council_number_format
    check (council_number is null or council_number ~ '^[A-Za-z0-9][A-Za-z0-9 ./-]{0,39}$')
);

select platform.enable_tenant_isolation('platform.staff_profile');

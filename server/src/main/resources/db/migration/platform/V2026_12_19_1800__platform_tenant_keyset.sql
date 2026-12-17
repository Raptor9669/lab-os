-- Each tenant's Tink keyset (ADR-061), which seals the secrets the lab gives us, such as its payment
-- gateway's keys. Kept wrapped by a key-encryption key with the tenant's ID as associated data, so
-- the row is useless without that key, or for another tenant. `key_reference` names the key.
create table platform.tenant_keyset (
  tenant_id      uuid primary key references platform.tenant (id),
  wrapped_keyset bytea not null,
  key_reference  text not null,
  created_at     timestamptz not null,
  constraint tenant_keyset_key_reference_length check (char_length(key_reference) between 1 and 200)
);
select platform.enable_tenant_isolation('platform.tenant_keyset');

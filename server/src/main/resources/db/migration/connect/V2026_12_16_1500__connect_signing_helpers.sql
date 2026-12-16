-- Signing helpers (REQ-CONN-008, REQ-CONN-009, ADR-049): the second kind of device. An agent
-- belongs to a site; a signing helper belongs to one person, the signatory who paired it, and to no
-- site. Both keep the same certificates, inbox and queued messages.

alter table connect.device drop constraint device_kind_check;
alter table connect.device add constraint device_kind_check check (kind in ('agent', 'signing_helper'));

alter table connect.device alter column site_id drop not null;
alter table connect.device add column user_id uuid;
alter table connect.device add constraint device_kind_owner check (
  case kind
    when 'agent' then site_id is not null and user_id is null
    else site_id is null and user_id is not null
  end
);

-- The address the device's channel came from at its last hello: an agent's is its site's network,
-- which is how a signing helper on the same network shows that its signatory is at the site. Kept
-- as PostgreSQL writes an inet, so one address is always written one way.
alter table connect.device add column address text;
alter table connect.device add constraint device_address_check check (address is null or address = host(address::inet));
grant update (address) on connect.device to labos_app;

create index device_user_idx on connect.device (tenant_id, user_id) where kind = 'signing_helper';

-- A signing helper's request to pair. The helper shows the code; a signatory signed in to the staff
-- web enters it within the time allowed, and the helper becomes theirs. Only the code's SHA-256 hash
-- is kept. The certificate request and the certificate issued are public, and the helper fetches
-- the certificate with the pairing's ID; only the helper holds the key that makes it of use.
create table connect.pairing (
  id          uuid primary key,
  tenant_id   uuid not null references platform.tenant (id),
  code_hash   text not null,
  csr         text not null,
  created_at  timestamptz not null,
  expires_at  timestamptz not null,
  paired_at   timestamptz,
  paired_by   uuid,
  device_id   uuid,
  -- The helper's certificate, then the device CA's, in PEM.
  certificate text,
  constraint pairing_hash_key unique (tenant_id, code_hash),
  constraint pairing_device_fk foreign key (tenant_id, device_id) references connect.device (tenant_id, id),
  constraint pairing_expiry check (expires_at > created_at),
  constraint pairing_use check (
    (paired_at is null) = (paired_by is null)
    and (paired_at is null) = (device_id is null)
    and (paired_at is null) = (certificate is null)
  )
);

select platform.enable_tenant_isolation('connect.pairing');
grant update (paired_at, paired_by, device_id, certificate) on connect.pairing to labos_app;

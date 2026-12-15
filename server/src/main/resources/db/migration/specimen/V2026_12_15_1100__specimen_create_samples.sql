-- The specimen schema: sample-ID blocks and samples (REQ-SPEC-001, REQ-SPEC-002, REQ-SPEC-003,
-- ADR-041, guide §22.13).
--
-- A sample keeps no copy of its patient: it reads the visit's copy through orders. Visits and their
-- items are orders' rows, held by ID: modules share no foreign keys, except to the tenancy that
-- every module's rows belong to.

create schema specimen;
grant usage on schema specimen to labos_app;

-- Read and insert only, unless a table grants more below: nothing here is ever deleted.
alter default privileges for role labos_owner in schema specimen
  grant select, insert on tables to labos_app;

-- A site's run of sample serials (guide §6.4). A lab's serials run from 1 to 999,999,999. A new
-- block starts after the lab's last block ends, under a lock on the lab's blocks, so blocks never
-- overlap; a site draws its serials from its open block in order, under a lock on the site's IDs.
create table specimen.sample_id_block (
  id          uuid primary key,
  tenant_id   uuid not null references platform.tenant (id),
  site_id     uuid not null,
  first_value integer not null,
  last_value  integer not null,
  -- The last serial drawn from the block, or null before its first.
  last_drawn  integer,
  created_at  timestamptz not null,
  constraint sample_id_block_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  constraint sample_id_block_first_key unique (tenant_id, first_value),
  constraint sample_id_block_range check (first_value between 1 and last_value and last_value <= 999999999),
  constraint sample_id_block_drawn check (last_drawn between first_value and last_value)
);

select platform.enable_tenant_isolation('specimen.sample_id_block');
grant update (last_drawn) on specimen.sample_id_block to labos_app;

create index sample_id_block_site_idx on specimen.sample_id_block (tenant_id, site_id, first_value);

-- A tube, from its label on. Its site is the visit's.
create table specimen.specimen (
  id           uuid primary key,
  tenant_id    uuid not null references platform.tenant (id),
  site_id      uuid not null,
  -- The serial's 9 digits and a Damm check digit: what the label's barcode holds.
  sample_id    text not null,
  visit_id     uuid not null,
  -- The sample's place among the visit's, from 1, in the order of draw.
  position     smallint not null,
  tube         text not null,
  -- The last step recorded. In transit, rejection, storage and disposal come in August.
  status       text not null,
  labelled_at  timestamptz not null,
  labelled_by  uuid,
  collected_at timestamptz,
  collected_by uuid,
  received_at  timestamptz,
  received_by  uuid,
  accepted_at  timestamptz,
  accepted_by  uuid,
  constraint specimen_tenant_id_key unique (tenant_id, id),
  constraint specimen_sample_id_key unique (tenant_id, sample_id),
  constraint specimen_position_key unique (tenant_id, visit_id, position),
  constraint specimen_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  constraint specimen_sample_id_format check (sample_id ~ '^[0-9]{10}$'),
  constraint specimen_position_positive check (position > 0),
  constraint specimen_tube_known
    check (tube in ('citrate', 'serum', 'heparin', 'edta', 'fluoride', 'urine', 'stool', 'other')),
  constraint specimen_status_known check (status in ('labelled', 'collected', 'received', 'accepted')),
  -- A step has its time once the sample has reached it, and only then.
  constraint specimen_collected check ((collected_at is null) = (status = 'labelled')),
  constraint specimen_received check ((received_at is null) = (status in ('labelled', 'collected'))),
  constraint specimen_accepted check ((accepted_at is null) = (status <> 'accepted')),
  constraint specimen_steps_in_order
    check (collected_at >= labelled_at and received_at >= collected_at and accepted_at >= received_at)
);

select platform.enable_tenant_isolation('specimen.specimen');
grant update (status, collected_at, collected_by, received_at, received_by, accepted_at, accepted_by)
  on specimen.specimen to labos_app;

-- A step's time and who recorded it never change once recorded (REQ-SPEC-003).
create function specimen.specimen_steps_never_change() returns trigger
  language plpgsql
  as $$
begin
  if (old.collected_at is not null and (new.collected_at, new.collected_by) is distinct from (old.collected_at, old.collected_by))
    or (old.received_at is not null and (new.received_at, new.received_by) is distinct from (old.received_at, old.received_by))
    or (old.accepted_at is not null and (new.accepted_at, new.accepted_by) is distinct from (old.accepted_at, old.accepted_by)) then
    raise exception 'sample % keeps the steps recorded for it', old.id using errcode = 'check_violation';
  end if;
  return new;
end;
$$;

create trigger specimen_steps_never_change
  before update on specimen.specimen
  for each row execute function specimen.specimen_steps_never_change();

-- The tests a sample carries: its visit's order items.
create table specimen.specimen_item (
  tenant_id     uuid not null references platform.tenant (id),
  specimen_id   uuid not null,
  order_item_id uuid not null,
  constraint specimen_item_pkey primary key (specimen_id, order_item_id),
  constraint specimen_item_specimen_fk foreign key (tenant_id, specimen_id) references specimen.specimen (tenant_id, id)
);

select platform.enable_tenant_isolation('specimen.specimen_item');

-- Sample storage and disposal (ADR-064): each site's racks, where accepted samples are stored, how
-- long each tube type is kept, and each sample's disposal by its biomedical waste category.

alter table specimen.specimen drop constraint specimen_status_known;
alter table specimen.specimen add constraint specimen_status_known
  check (status in ('labelled', 'collected', 'received', 'accepted', 'rejected', 'stored', 'disposed'));
-- Stored and disposed samples were accepted, except a rejected sample disposed of.
alter table specimen.specimen drop constraint specimen_accepted;
alter table specimen.specimen add constraint specimen_accepted check (
  case
    when status in ('accepted', 'stored') then accepted_at is not null
    when status = 'disposed' then true
    else accepted_at is null
  end
);

create table specimen.storage_rack (
  id          uuid primary key,
  tenant_id   uuid not null references platform.tenant (id),
  site_id     uuid not null,
  name        text not null,
  -- Rows are lettered A to Z, columns numbered from 1.
  row_count    smallint not null,
  column_count smallint not null,
  temperature text not null,
  created_at  timestamptz not null,
  created_by  uuid,
  retired_at  timestamptz,
  retired_by  uuid,
  constraint storage_rack_tenant_id_key unique (tenant_id, id),
  constraint storage_rack_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  constraint storage_rack_name_size check (char_length(name) between 1 and 40 and name = btrim(name)),
  constraint storage_rack_rows_range check (row_count between 1 and 26),
  constraint storage_rack_columns_range check (column_count between 1 and 30),
  constraint storage_rack_temperature_known check (temperature in ('room', 'fridge', 'frozen')),
  constraint storage_rack_retired check (retired_at >= created_at)
);

select platform.enable_tenant_isolation('specimen.storage_rack');
grant update (retired_at, retired_by) on specimen.storage_rack to labos_app;

-- A name is used once among a site's racks in use.
create unique index storage_rack_name_key on specimen.storage_rack (tenant_id, site_id, lower(name)) where retired_at is null;

-- Where a sample is stored: the row stays after a disposal, with when it freed the position.
create table specimen.storage (
  tenant_id   uuid not null references platform.tenant (id),
  specimen_id uuid not null,
  rack_id     uuid not null,
  position    text not null,
  stored_at   timestamptz not null,
  stored_by   uuid,
  freed_at    timestamptz,
  constraint storage_pkey primary key (tenant_id, specimen_id),
  constraint storage_specimen_fk foreign key (tenant_id, specimen_id) references specimen.specimen (tenant_id, id),
  constraint storage_rack_fk foreign key (tenant_id, rack_id) references specimen.storage_rack (tenant_id, id),
  constraint storage_position_format check (position ~ '^[A-Z]([1-9]|[12][0-9]|30)$'),
  constraint storage_freed check (freed_at >= stored_at)
);

select platform.enable_tenant_isolation('specimen.storage');
grant update (rack_id, position, stored_at, stored_by, freed_at) on specimen.storage to labos_app;

-- A position holds one sample at a time.
create unique index storage_position_key on specimen.storage (tenant_id, rack_id, position) where freed_at is null;
create index storage_due_idx on specimen.storage (tenant_id, stored_at) where freed_at is null;

-- A freed position stays freed.
create function specimen.storage_frees_once() returns trigger
  language plpgsql
  as $$
begin
  if old.freed_at is not null then
    raise exception 'sample % was disposed of', old.specimen_id using errcode = 'check_violation';
  end if;
  return new;
end;
$$;

create trigger storage_frees_once
  before update on specimen.storage
  for each row execute function specimen.storage_frees_once();

-- How many days a stored sample of each tube type is kept; without days, until the lab disposes of it.
create table specimen.retention (
  tenant_id  uuid not null references platform.tenant (id),
  tube       text not null,
  days       smallint,
  updated_at timestamptz not null,
  updated_by uuid,
  constraint retention_pkey primary key (tenant_id, tube),
  constraint retention_tube_known
    check (tube in ('citrate', 'serum', 'heparin', 'edta', 'fluoride', 'urine', 'stool', 'other')),
  constraint retention_days_range check (days between 1 and 3650)
);

select platform.enable_tenant_isolation('specimen.retention');
grant update (days, updated_at, updated_by) on specimen.retention to labos_app;

-- Each sample's disposal, once and for all.
create table specimen.disposal (
  tenant_id   uuid not null references platform.tenant (id),
  specimen_id uuid not null,
  category    text not null,
  disposed_at timestamptz not null,
  disposed_by uuid,
  constraint disposal_pkey primary key (tenant_id, specimen_id),
  constraint disposal_specimen_fk foreign key (tenant_id, specimen_id) references specimen.specimen (tenant_id, id),
  constraint disposal_category_known check (category in ('yellow', 'red', 'white', 'blue'))
);

select platform.enable_tenant_isolation('specimen.disposal');

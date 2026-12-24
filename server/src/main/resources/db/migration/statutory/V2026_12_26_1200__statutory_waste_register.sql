-- The biomedical-waste register (REQ-STAT-001 to 003, ADR-109): each bag as it is closed, by
-- category, and each handover of bags to the treatment facility (CBWTF). A bag recorded wrongly is
-- struck out with a reason and stays on the register; nothing is deleted.
create schema statutory;
grant usage on schema statutory to labos_app;

-- Read and insert only, unless a table grants more below: nothing here is ever deleted.
alter default privileges for role labos_owner in schema statutory
  grant select, insert on tables to labos_app;

create table statutory.waste_handover (
  id              uuid primary key,
  tenant_id       uuid not null references platform.tenant (id),
  site_id         uuid not null,
  facility        text not null,
  vehicle_number  text not null,
  -- Who took the bags, for the facility.
  collector_name  text not null,
  -- The number on the facility's receipt, when it gives one.
  receipt_number  text,
  handed_over_at  timestamptz not null,
  handed_over_by  uuid not null,
  constraint waste_handover_tenant_id_key unique (tenant_id, id),
  constraint waste_handover_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  constraint waste_handover_facility_length check (length(facility) between 1 and 200),
  constraint waste_handover_vehicle_length check (length(vehicle_number) between 1 and 20),
  constraint waste_handover_collector_length check (length(collector_name) between 1 and 100),
  constraint waste_handover_receipt_length check (length(receipt_number) between 1 and 60)
);

create table statutory.waste_bag (
  id            uuid primary key,
  tenant_id     uuid not null references platform.tenant (id),
  site_id       uuid not null,
  -- The bag's own bar code, as the facility's label prints it.
  barcode       text not null,
  category      text not null,
  weight_grams  integer not null,
  pretreatment  text not null,
  closed_at     timestamptz not null,
  closed_by     uuid not null,
  handover_id   uuid,
  struck_at     timestamptz,
  struck_by     uuid,
  struck_reason text,
  version       integer not null default 1,
  constraint waste_bag_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  constraint waste_bag_handover_fk foreign key (tenant_id, handover_id) references statutory.waste_handover (tenant_id, id),
  constraint waste_bag_barcode_length check (length(barcode) between 4 and 60),
  constraint waste_bag_category_known check (category in ('yellow', 'red', 'white', 'blue')),
  constraint waste_bag_weight_range check (weight_grams between 1 and 100000),
  constraint waste_bag_pretreatment_known check (pretreatment in ('none', 'autoclave', 'microwave', 'chemical')),
  constraint waste_bag_struck_reason_length check (length(struck_reason) between 1 and 500),
  constraint waste_bag_struck_whole
    check ((struck_at is null) = (struck_by is null) and (struck_at is null) = (struck_reason is null)),
  constraint waste_bag_struck_or_handed_over check (struck_at is null or handover_id is null)
);

-- A bar code names one bag; one struck out frees it, to record the bag again as it is.
create unique index waste_bag_barcode_key on statutory.waste_bag (tenant_id, barcode) where struck_at is null;
create index waste_bag_waiting on statutory.waste_bag (tenant_id, site_id, closed_at) where handover_id is null and struck_at is null;
create index waste_bag_register on statutory.waste_bag (tenant_id, site_id, closed_at);
create index waste_bag_handover on statutory.waste_bag (tenant_id, handover_id) where handover_id is not null;
create index waste_handover_register on statutory.waste_handover (tenant_id, site_id, handed_over_at);

select platform.enable_tenant_isolation('statutory.waste_handover');
select platform.enable_tenant_isolation('statutory.waste_bag');
grant update (handover_id, struck_at, struck_by, struck_reason, version) on statutory.waste_bag to labos_app;

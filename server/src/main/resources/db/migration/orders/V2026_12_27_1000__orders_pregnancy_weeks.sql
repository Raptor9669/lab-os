-- How far a pregnancy was at a visit (ADR-110, REQ-ORDR-018): completed weeks on the day of the
-- visit, which reference ranges by trimester go by. A visit's row still never changes.
alter table orders.visit
  add column patient_gestation_weeks smallint,
  add constraint visit_gestation_check
    check (patient_gestation_weeks is null or (patient_pregnant is true and patient_gestation_weeks between 1 and 42));

-- What the desk recorded of a pregnancy, corrected, with what was recorded before, why and by whom.
-- The latest is the visit's; none means the visit goes by its own row.
create table orders.pregnancy_correction (
  id                       uuid primary key,
  tenant_id                uuid not null references platform.tenant (id),
  visit_id                 uuid not null,
  previous_pregnant        boolean,
  previous_gestation_weeks smallint,
  pregnant                 boolean,
  gestation_weeks          smallint,
  reason                   text not null,
  corrected_by             uuid not null,
  corrected_at             timestamptz not null,
  constraint pregnancy_correction_visit_fk foreign key (tenant_id, visit_id) references orders.visit (tenant_id, id),
  constraint pregnancy_correction_by_fk foreign key (tenant_id, corrected_by) references platform.app_user (tenant_id, id),
  constraint pregnancy_correction_weeks_check
    check (gestation_weeks is null or (pregnant is true and gestation_weeks between 1 and 42)),
  constraint pregnancy_correction_changed_check
    check (previous_pregnant is distinct from pregnant or previous_gestation_weeks is distinct from gestation_weeks),
  constraint pregnancy_correction_reason_check check (char_length(reason) between 1 and 500)
);

select platform.enable_tenant_isolation('orders.pregnancy_correction');

create index pregnancy_correction_visit_idx on orders.pregnancy_correction (tenant_id, visit_id, corrected_at desc, id desc);

-- Aliquots (ADR-065): a sample poured from an accepted sample of the same visit, which takes some
-- of its tests. It keeps its first sample's collection and receipt, so its label, made later, is
-- the one step that may come after the step it would follow.

alter table specimen.specimen add column aliquot_of uuid;

-- An aliquot is of a sample of its own visit.
alter table specimen.specimen add constraint specimen_visit_key unique (tenant_id, id, visit_id);
alter table specimen.specimen add constraint specimen_aliquot_of_fk
  foreign key (tenant_id, aliquot_of, visit_id) references specimen.specimen (tenant_id, id, visit_id);
alter table specimen.specimen add constraint specimen_aliquot_not_itself check (aliquot_of <> id);

alter table specimen.specimen drop constraint specimen_steps_in_order;
alter table specimen.specimen add constraint specimen_steps_in_order
  check ((aliquot_of is not null or collected_at >= labelled_at) and received_at >= collected_at and accepted_at >= received_at);

create index specimen_aliquot_of_idx on specimen.specimen (tenant_id, aliquot_of) where aliquot_of is not null;

-- The tests an aliquot takes move to it, so each is carried by one of the samples the lab tests.
grant update (specimen_id) on specimen.specimen_item to labos_app;

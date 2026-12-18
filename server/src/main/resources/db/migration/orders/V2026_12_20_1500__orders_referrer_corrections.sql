-- Correcting a visit's referring doctor (ADR-057, ADR-074): the visit names the practitioner as
-- corrected, and each correction is kept, with who was named before, why and by whom.

grant update (referring_practitioner_id, referring_name, referring_qualification) on orders.visit to labos_app;

create table orders.referrer_correction (
  id                       uuid primary key,
  tenant_id                uuid not null references platform.tenant (id),
  visit_id                 uuid not null,
  previous_practitioner_id uuid,
  previous_name            text,
  previous_qualification   text,
  practitioner_id          uuid,
  name                     text,
  qualification            text,
  reason                   text not null,
  corrected_by             uuid not null,
  corrected_at             timestamptz not null,
  constraint referrer_correction_visit_fk foreign key (tenant_id, visit_id) references orders.visit (tenant_id, id),
  constraint referrer_correction_by_fk foreign key (tenant_id, corrected_by) references platform.app_user (tenant_id, id),
  constraint referrer_correction_previous_check
    check ((previous_practitioner_id is null) = (previous_name is null) and (previous_qualification is null or previous_name is not null)),
  constraint referrer_correction_named_check
    check ((practitioner_id is null) = (name is null) and (qualification is null or name is not null)),
  constraint referrer_correction_changed_check check (previous_practitioner_id is distinct from practitioner_id),
  constraint referrer_correction_reason_check check (char_length(reason) between 1 and 500)
);

select platform.enable_tenant_isolation('orders.referrer_correction');

create index referrer_correction_visit_idx on orders.referrer_correction (tenant_id, visit_id, corrected_at);

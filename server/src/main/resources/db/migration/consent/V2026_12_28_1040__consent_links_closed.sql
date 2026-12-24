-- When a number leaves a patient's record, the links the lab sent it stop opening (ADR-140). A
-- privacy page link doesn't say where it went, so all the patient's links so far close; their next
-- message carries a new one.
alter table consent.privacy_link
  add column closed_at timestamptz,
  add constraint privacy_link_closed_after_issued check (closed_at is null or closed_at >= issued_at);

grant update (closed_at) on consent.privacy_link to labos_app;

create index privacy_link_open_idx on consent.privacy_link (tenant_id, patient_id) where closed_at is null;

alter table consent.invitation
  drop constraint invitation_closed_reason_known,
  add constraint invitation_closed_reason_known check (closed_reason in ('answered', 'replaced', 'number-removed'));

-- The downtime kit and back-entry (ADR-092, guide §6.2, §22.13).
--
-- A downtime block is a run of the lab's serials for a site's pre-printed labels: cut from the
-- lab's serials like any block, so it never collides with one, and never drawn by labelling.
alter table specimen.sample_id_block
  add column kind text not null default 'normal',
  add column created_by uuid,
  add constraint sample_id_block_kind_check check (kind in ('normal', 'downtime')),
  add constraint sample_id_block_downtime_undrawn check (kind = 'normal' or last_drawn is null);
alter table specimen.sample_id_block alter column kind drop default;

create index sample_id_block_downtime_idx on specimen.sample_id_block (tenant_id, site_id, kind, first_value);

-- A sample back-entered after an outage keeps its real times of collection and receipt, and when it
-- was entered: its entry mode is back_entry, and recorded_at is when it was entered (plan §6.4).
alter table specimen.specimen
  add column entry_mode text not null default 'live',
  add column recorded_at timestamptz,
  add constraint specimen_entry_mode_check check (entry_mode in ('live', 'back_entry')),
  add constraint specimen_back_entry check (
    (entry_mode = 'back_entry') = (recorded_at is not null)
    and (recorded_at is null or (received_at is not null and recorded_at >= received_at))
  );
alter table specimen.specimen alter column entry_mode drop default;

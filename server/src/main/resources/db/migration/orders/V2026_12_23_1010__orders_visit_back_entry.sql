-- Back-entered visits (ADR-092): a visit registered on paper during an outage, entered later with
-- when it really happened and the paper form's bill number, waiting for the lab admin's review.
create table orders.visit_back_entry (
  visit_id        uuid primary key,
  tenant_id       uuid not null references platform.tenant (id),
  occurred_at     timestamptz not null,
  paper_reference text,
  recorded_at     timestamptz not null,
  recorded_by     uuid not null,
  reviewed_at     timestamptz,
  reviewed_by     uuid,
  review_note     text,
  constraint visit_back_entry_visit_fk foreign key (tenant_id, visit_id) references orders.visit (tenant_id, id),
  constraint visit_back_entry_in_past check (occurred_at <= recorded_at),
  constraint visit_back_entry_paper_reference_check
    check (paper_reference is null or paper_reference ~ '^[A-Za-z0-9/-]{1,40}$'),
  constraint visit_back_entry_reviewed check (
    (reviewed_at is null) = (reviewed_by is null)
    and (reviewed_at is not null or review_note is null)
    and (reviewed_at is null or reviewed_at >= recorded_at)
  ),
  constraint visit_back_entry_note_check check (review_note is null or length(btrim(review_note)) between 1 and 500)
);
select platform.enable_tenant_isolation('orders.visit_back_entry');
grant update (reviewed_at, reviewed_by, review_note) on orders.visit_back_entry to labos_app;

create index visit_back_entry_awaiting_idx on orders.visit_back_entry (tenant_id, recorded_at) where reviewed_at is null;

-- A review is recorded once.
create function orders.visit_back_entry_reviewed_once() returns trigger
  language plpgsql
  as $$
begin
  if old.reviewed_at is not null then
    raise exception 'back-entered visit % is reviewed already', old.visit_id using errcode = 'check_violation';
  end if;
  return new;
end;
$$;

create trigger visit_back_entry_reviewed_once
  before update on orders.visit_back_entry
  for each row execute function orders.visit_back_entry_reviewed_once();

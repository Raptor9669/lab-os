-- A test the reference lab didn't do, or that went to the wrong one, comes back to the bench and may be sent out again
-- (REQ-ORDR-024, ADR-143). What was sent stays as it was.
alter table orders.send_out
  add column returned_at   timestamptz,
  add column returned_by   uuid,
  add column return_reason text,
  add constraint send_out_return_reason_size check (
    char_length(return_reason) between 3 and 200 and return_reason = btrim(return_reason)
  ),
  add constraint send_out_returned check (
    (returned_at is null) = (return_reason is null)
    and (returned_at is not null or returned_by is null)
    and returned_at >= dispatched_at
  ),
  drop constraint send_out_item_once;
grant update (returned_at, returned_by, return_reason) on orders.send_out to labos_app;

-- A test is at one reference lab at a time.
create unique index send_out_item_out on orders.send_out (tenant_id, order_item_id) where returned_at is null;
create index send_out_item_idx on orders.send_out (tenant_id, order_item_id);
create index send_out_returned_idx on orders.send_out (tenant_id, site_id, returned_at) where returned_at is not null;

create function orders.send_out_returned_once() returns trigger
  language plpgsql
  as $$
begin
  if old.returned_at is not null then
    raise exception 'send-out % came back, and stays as recorded', old.id using errcode = 'check_violation';
  end if;
  return new;
end;
$$;

create trigger send_out_returned_once
  before update on orders.send_out
  for each row execute function orders.send_out_returned_once();

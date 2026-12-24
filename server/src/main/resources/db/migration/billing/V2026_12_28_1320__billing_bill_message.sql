-- Each message that told a patient what their bill came to (REQ-BILL-032, ADR-159): its channel, when and by
-- whom. What it said is worked out from the bill, and the number it went to stays with the patient's record.
create table billing.bill_message (
  id         uuid primary key,
  tenant_id  uuid not null references platform.tenant (id),
  bill_id    uuid not null,
  channel    text not null,
  -- The message in integration's outbox.
  message_id uuid not null,
  sent_at    timestamptz not null,
  sent_by    uuid not null,
  constraint bill_message_bill_fk foreign key (tenant_id, bill_id) references billing.bill (tenant_id, id),
  constraint bill_message_sent_by_fk foreign key (tenant_id, sent_by) references platform.app_user (tenant_id, id),
  constraint bill_message_channel_known check (channel in ('sms', 'whatsapp'))
);

select platform.enable_tenant_isolation('billing.bill_message');
-- It goes with its bill, once the bill's own time to be kept is over (ADR-115).
grant select, delete on billing.bill_message to labos_retention;

create index bill_message_bill on billing.bill_message (tenant_id, bill_id, sent_at);

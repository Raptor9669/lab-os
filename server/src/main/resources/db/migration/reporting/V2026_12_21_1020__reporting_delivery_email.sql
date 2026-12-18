-- Reporting: a report's link by email too, to the patient's own address (implementation guide
-- §12.4, ADR-081). An email delivery's recipient is the address as the record had it.

alter table reporting.delivery
  drop constraint delivery_channel_check,
  drop constraint delivery_recipient_check;

alter table reporting.delivery
  add constraint delivery_channel_check check (channel in ('whatsapp', 'sms', 'email')),
  add constraint delivery_recipient_check check (
    case
      when channel = 'email' then char_length(recipient) <= 254 and recipient like '_%@_%'
      else recipient ~ '^[6-9][0-9]{9}$'
    end
  ),
  -- The doctor's copy goes by WhatsApp or SMS only (ADR-080).
  add constraint delivery_doctor_channel_check check (practitioner_id is null or channel <> 'email');

-- Integration: messages by email too, from our address under the lab's name (implementation guide
-- §12.4, ADR-081). An email's recipient is an address in the form EmailAddresses accepts.

alter table integration.outbound_message
  drop constraint outbound_message_channel_known,
  drop constraint outbound_message_recipient_format;

alter table integration.outbound_message
  add constraint outbound_message_channel_known check (channel in ('sms', 'whatsapp', 'email')),
  add constraint outbound_message_recipient_format check (
    case
      when channel = 'email' then char_length(recipient) <= 254
        and recipient ~ '^[A-Za-z0-9!#$%&''*+/=?^_`{|}~-]+(\.[A-Za-z0-9!#$%&''*+/=?^_`{|}~-]+)*@[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?(\.[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?)+$'
      else recipient ~ '^[6-9][0-9]{9}$'
    end
  );

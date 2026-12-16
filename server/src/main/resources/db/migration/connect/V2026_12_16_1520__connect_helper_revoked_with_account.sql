-- A signing helper is revoked with its signatory's account when the account is deactivated
-- (ADR-049): the system's act, by no one, as the audit trail's deactivation records who did that.
-- Every other revocation still names who revoked the device.
alter table connect.device drop constraint device_revocation;
alter table connect.device add constraint device_revocation check (
  (status = 'revoked') = (revoked_at is not null)
  and (revoked_by is null or revoked_at is not null)
  and (revoked_at is null or revoked_by is not null or kind = 'signing_helper')
);

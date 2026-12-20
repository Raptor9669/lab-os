-- A sample is rejected after acceptance too (ADR-102): a rejected sample may have been accepted.

alter table specimen.specimen drop constraint specimen_accepted;
alter table specimen.specimen add constraint specimen_accepted check (
  case
    when status in ('accepted', 'stored') then accepted_at is not null
    when status in ('disposed', 'rejected') then true
    else accepted_at is null
  end
);

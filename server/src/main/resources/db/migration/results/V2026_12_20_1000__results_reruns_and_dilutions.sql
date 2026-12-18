-- Reruns and dilutions (implementation guide §22.16, ADR-069): each revision says whether it is an
-- entry, a rerun of the same sample or a reading on a diluted one, with the dilution's factor.

alter table results.result_revision
  add column kind            text not null default 'entry',
  add column dilution_factor integer;

-- An analyzer's value that replaced one was the sample run again. The facts recorded don't change:
-- only what kind of value each was is now written down.
update results.result_revision set kind = 'rerun' where source = 'analyzer' and number > 1;

alter table results.result_revision
  alter column kind drop default,
  add constraint result_revision_kind_check check (kind in ('entry', 'rerun', 'dilution')),
  add constraint result_revision_rerun check (kind <> 'rerun' or number > 1),
  add constraint result_revision_dilution check ((kind = 'dilution') = (dilution_factor is not null)),
  add constraint result_revision_dilution_factor check (dilution_factor between 2 and 10000);

-- A paper form's bill number is back-entered once at a site (REQ-ORDR-017): entering the same
-- form twice would make its visit, bill and samples twice. A back-entry keeps its visit's site
-- so that the database refuses the second, however close together the two are entered.
--
-- Back-entries already recorded take their visit's site and say nothing else new. The trigger
-- that stops a reviewed back-entry from being rewritten is set aside for this one change, inside
-- this migration's transaction, and back before it commits.
alter table orders.visit_back_entry add column site_id uuid;

alter table orders.visit_back_entry disable trigger visit_back_entry_reviewed_once;

update orders.visit_back_entry b
   set site_id = v.site_id
  from orders.visit v
 where v.tenant_id = b.tenant_id and v.id = b.visit_id;

alter table orders.visit_back_entry enable trigger visit_back_entry_reviewed_once;

alter table orders.visit_back_entry
  alter column site_id set not null,
  add constraint visit_back_entry_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id);

create unique index visit_back_entry_paper_reference_key
  on orders.visit_back_entry (tenant_id, site_id, paper_reference) where paper_reference is not null;

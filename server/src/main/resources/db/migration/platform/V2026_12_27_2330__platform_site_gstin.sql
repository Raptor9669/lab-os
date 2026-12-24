-- The GST registration a site's bills name (REQ-PLAT-022, ADR-135): the lab's own detail, set by its
-- admin. A lab with only exempt services may have none.
alter table platform.site
  add column gstin text,
  add constraint site_gstin_format check (gstin ~ '^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$');

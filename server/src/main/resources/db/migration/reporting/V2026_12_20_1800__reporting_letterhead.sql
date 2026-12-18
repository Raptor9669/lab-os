-- Printing on pre-printed letterhead (plan §3.8, implementation guide §10.2, ADR-077). A lab that
-- has stationery gives the room its letterhead takes at the top and bottom of the page; a signed
-- version then prints, beside its signed PDF, a copy without our header, inside those margins.

alter table reporting.report_settings
  add column letterhead_top_mm    integer,
  add column letterhead_bottom_mm integer,
  add constraint report_settings_letterhead_check check (
    (letterhead_top_mm is null) = (letterhead_bottom_mm is null)
    and (letterhead_top_mm is null or (letterhead_top_mm between 20 and 120 and letterhead_bottom_mm between 15 and 60))
  );

grant update (letterhead_top_mm, letterhead_bottom_mm) on reporting.report_settings to labos_app;

-- What a batch's report printed as it was signed, kept with its PDF until the batch closes.
alter table reporting.sign_batch_item add column model jsonb;
grant update (model) on reporting.sign_batch_item to labos_app;

-- What each signed version printed, as its render model, so a copy for letterhead prints exactly
-- what was signed (guide §10.2: any report can be reproduced). Kept with the version, never changed.
create table reporting.report_version_model (
  tenant_id  uuid not null references platform.tenant (id),
  version_id uuid not null,
  model      jsonb not null,
  constraint report_version_model_pkey primary key (tenant_id, version_id),
  constraint report_version_model_version_fk foreign key (tenant_id, version_id) references reporting.report_version (tenant_id, id)
);

select platform.enable_tenant_isolation('reporting.report_version_model');

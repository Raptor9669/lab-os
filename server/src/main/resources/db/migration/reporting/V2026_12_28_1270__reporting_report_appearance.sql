-- How the lab's reports look (implementation guide §10.2, ADR-155): its logo, the typeface, the side the
-- signatory's block and the NABL symbol print on, and a line at the foot of every page. The defaults
-- print as before. The logo is a write-once file; its SHA-256 tells one logo from another.
alter table reporting.report_settings
  add column logo_file      text,
  add column logo_sha256    bytea,
  add column typeface       text not null default 'sans',
  add column signature_side text not null default 'left',
  add column symbol_side    text not null default 'right',
  add column footer         text,
  add constraint report_settings_logo_check check ((logo_file is null) = (logo_sha256 is null)),
  add constraint report_settings_typeface_check check (typeface in ('sans', 'serif')),
  add constraint report_settings_signature_side_check check (signature_side in ('left', 'right')),
  add constraint report_settings_symbol_side_check check (symbol_side in ('left', 'right')),
  add constraint report_settings_footer_check check (char_length(footer) between 1 and 200);

grant update (logo_file, logo_sha256, typeface, signature_side, symbol_side, footer) on reporting.report_settings to labos_app;

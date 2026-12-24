-- Whether a report's link shows its results on the page, beside the PDF (REQ-REPT-046, ADR-158). Off for
-- every lab until its admin turns it on.
alter table reporting.delivery_settings add column results_on_page boolean not null default false;

grant update (results_on_page) on reporting.delivery_settings to labos_app;

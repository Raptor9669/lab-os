-- Holding reports for dues (implementation guide §22.17, ADR-072): whether a signed report waits for
-- its visit's bill to be paid. Off for every lab until its admin turns it on.

alter table reporting.delivery_settings add column hold_for_dues boolean not null default false;

grant update (hold_for_dues) on reporting.delivery_settings to labos_app;

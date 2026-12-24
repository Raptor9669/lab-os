-- Where an analyzer that asks for its samples' tests takes them, on a connection the device makes to
-- it (REQ-INST-017, ADR-134). Only an analyzer that connects to the device has one.
alter table instruments.analyzer
  add column orders_port integer,
  add constraint analyzer_orders_port_check
    check (orders_port is null or (link_mode = 'listen' and orders_port between 1 and 65535));

grant update (orders_port) on instruments.analyzer to labos_app;

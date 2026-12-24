-- Analyzers on a serial port of the device's PC (ADR-124). An analyzer has a host and a port of the
-- lab's network, or a serial port and how its line is set. Dialects now include HL7 v2 ones (ADR-125).
alter table instruments.analyzer
  alter column host drop not null,
  alter column port drop not null,
  add column serial_port  text,
  add column baud_rate    integer,
  add column data_bits    integer,
  add column parity       text,
  add column stop_bits    integer,
  add column flow_control text,
  drop constraint analyzer_link_mode_check,
  add constraint analyzer_link_mode_check check (link_mode in ('connect', 'listen', 'serial')),
  add constraint analyzer_link_check check (
    case when link_mode = 'serial'
      then num_nulls(serial_port, baud_rate, data_bits, parity, stop_bits, flow_control) = 0 and num_nonnulls(host, port) = 0
      else num_nulls(host, port) = 0 and num_nonnulls(serial_port, baud_rate, data_bits, parity, stop_bits, flow_control) = 0
    end
  ),
  add constraint analyzer_serial_port_check check (length(serial_port) between 1 and 255),
  add constraint analyzer_baud_rate_check check (baud_rate between 300 and 115200),
  add constraint analyzer_data_bits_check check (data_bits in (7, 8)),
  add constraint analyzer_parity_check check (parity in ('none', 'odd', 'even')),
  add constraint analyzer_stop_bits_check check (stop_bits in (1, 2)),
  add constraint analyzer_flow_control_check check (flow_control in ('none', 'rts-cts', 'xon-xoff'));

-- Two analyzers can't share one serial port of one device.
create unique index analyzer_serial_port_key on instruments.analyzer (tenant_id, device_id, serial_port)
  where status <> 'retired' and link_mode = 'serial';

grant update (serial_port, baud_rate, data_bits, parity, stop_bits, flow_control) on instruments.analyzer to labos_app;

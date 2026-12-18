-- Report printers (ADR-082): a print queue on the device's PC, optionally with a tray, in place of
-- a label printer's language and network address.
alter table connect.printer
  add column kind text not null default 'label',
  add column queue text,
  add column tray text,
  alter column language drop not null,
  alter column host drop not null,
  alter column port drop not null,
  add constraint printer_kind_check check (kind in ('label', 'report')),
  add constraint printer_queue_check check (queue is null or length(queue) between 1 and 200),
  add constraint printer_tray_check check (tray is null or length(tray) between 1 and 200),
  add constraint printer_connection check (
    case kind
      when 'label' then language is not null and host is not null and port is not null and queue is null and tray is null
      else language is null and host is null and port is null and queue is not null
    end
  );

alter table connect.printer alter column kind drop default;

-- A document job prints its PDF in one to five copies; a label job always once.
alter table connect.print_job
  add column copies integer not null default 1,
  add constraint print_job_copies_check check (copies between 1 and 5);

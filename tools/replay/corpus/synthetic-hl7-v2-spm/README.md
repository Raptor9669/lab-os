# synthetic-hl7-v2-spm: synthetic recordings, not captured from any analyzer

These recordings were written by hand from the HL7 v2 standard for Lab OS's tests (ADR-125). They
are not captured from any analyzer, and they are not any make or model's traffic: the header names
the sender `SYNTHETIC`, and every value and sample ID is made up. They hold no patient data.

They exercise the `hl7-v2-spm` dialect, which reads the sample ID from SPM-2 and the control mark
from SPM-11:

- `results.hl7`: an OUL message with a sample and a control, whose specimens come before their
  orders, from an analyzer that asks for the application's acknowledgement only; then an ORU
  message, whose specimen follows its order.

The format is that of `synthetic-lis02-a2`.

# synthetic-hl7-v2-obr: synthetic recordings, not captured from any analyzer

These recordings were written by hand from the HL7 v2 standard for Lab OS's tests (ADR-125). They
are not captured from any analyzer, and they are not any make or model's traffic: the header names
the sender `SYNTHETIC`, and every value and sample ID is made up. They hold no patient data.

They exercise the `hl7-v2-obr` dialect, which reads the sample ID from OBR-3 and the control mark from
the specimen's role in OBR-15:

- `results.hl7`: a blood count and a structured number (`<5`) for one sample, with an encapsulated
  picture that is no result; a query, which is kept and rejected; and a control.

The format is that of `synthetic-lis02-a2`.

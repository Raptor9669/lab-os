# synthetic-ihe-law: synthetic recordings, not captured from any analyzer

These recordings were written by hand from IHE's Laboratory Analytical Workflow (LAW) profile, PaLM
TF-2b revision 11.0, for Lab OS's tests (ADR-134). They are not captured from any analyzer, and they
are not any make or model's traffic: the header names the sender `SYNTHETIC`, and every value and
sample ID is made up. They hold no patient data.

They exercise the `ihe-law` dialect, which reads the sample ID from SAC-3 and the control mark from
SPM-11, and answers the analyzer's queries:

- `workflow.hl7`: a query for a sample the order cache has, one for a sample it doesn't have, one for
  all work, which is refused, and then the results of a sample and of a control.

A LAW analyzer takes its orders on a connection of their own, so they aren't in the recording:
`OrderLineTest` in `lab-connect/agent` has them. The format is that of `synthetic-lis02-a2`.

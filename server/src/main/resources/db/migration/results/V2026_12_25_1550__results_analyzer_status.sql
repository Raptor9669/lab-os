-- The status an analyzer gave a value it sent, such as F for final or P for preliminary, as its
-- exact text (REQ-RSLT-025): a value it didn't send as settled is looked at on its own. Null for
-- a value recorded before this, which reads as no status.
alter table results.result_revision add column analyzer_status text;

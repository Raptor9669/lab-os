-- A test cancelled at its visit (ADR-100): its result is cancelled too. It keeps its values and,
-- when it was validated, who validated it and when; it leaves the worklists and never changes again.

alter table results.test_result
  drop constraint test_result_status_check,
  add constraint test_result_status_check check (status in ('in-process', 'to-validate', 'validated', 'cancelled')),
  drop constraint test_result_validation,
  add constraint test_result_validation check (
    (status = 'validated' or validated_at is null or status = 'cancelled')
    and (status <> 'validated' or validated_at is not null)
    and (validated_at is null) = (validated_by is null)
  );

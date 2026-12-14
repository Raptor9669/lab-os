-- Rights request codes in snake_case, as every API enum value is (ADR-024): the identity document
-- kinds voter_id and driving_licence, and the outcome partly_completed.
--
-- Requests already recorded keep what they say, only spelt the new way. The trigger that stops a
-- request from being rewritten is set aside for this one change, inside this migration's
-- transaction, and back before it commits.

alter table consent.rights_request
  drop constraint rights_request_identity_document_known,
  drop constraint rights_request_outcome_known,
  drop constraint rights_request_kept_for_erasure;

alter table consent.rights_request disable trigger rights_request_sets_once;

update consent.rights_request
   set identity_document = replace(identity_document, '-', '_')
 where identity_document in ('voter-id', 'driving-licence');

update consent.rights_request
   set outcome = 'partly_completed'
 where outcome = 'partly-completed';

alter table consent.rights_request enable trigger rights_request_sets_once;

alter table consent.rights_request
  add constraint rights_request_identity_document_known
    check (identity_document in ('aadhaar', 'pan', 'voter_id', 'driving_licence', 'passport', 'other')),
  add constraint rights_request_outcome_known check (outcome in ('completed', 'partly_completed', 'refused')),
  add constraint rights_request_kept_for_erasure check (kept is null or (type = 'erasure' and outcome <> 'completed'));

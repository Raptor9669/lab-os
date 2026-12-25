import type { ApiProblem } from '@labos/api-client';
import {
  getListTestMappingsQueryKey,
  type TestMapping,
  useProposeTestMapping,
  useReviewTestMapping,
} from '@labos/api-client/catalog';
import { latestProblem } from '@labos/api-client/outcomes';
import { Badge, Button, Field, TableCell, TableRow, Textarea } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';
import { useCan } from '../../app/session';
import { BaseTestDetails } from './base-test-details';
import { BaseTestPicker } from './base-test-picker';
import { CatalogPermissions } from './permissions';

/** The columns of the mappings table, for a row that spans them. */
export const MAPPING_COLUMNS = 3;

const MAX_NOTE_LENGTH = 500;
const PRECONDITION_FAILED = 412;

type Editing = 'none' | 'proposal' | 'rejection';

interface MappingRowProps {
  mapping: TestMapping;
  /** Called with what was done, once the server has it. */
  onDone: (message: string) => void;
}

/**
 * One of the lab's tests and its mapping. A lab admin or the pathologist proposes a base test;
 * the pathologist approves or rejects a proposal. Each change carries the version it was based on.
 */
export function MappingRow({ mapping, onDone }: MappingRowProps) {
  const { t } = useTranslation(['catalog', 'common']);
  const queryClient = useQueryClient();
  const canPropose = useCan(CatalogPermissions.propose);
  const canApprove = useCan(CatalogPermissions.approve);
  const [editing, setEditing] = useState<Editing>('none');
  const test = mapping.labName;
  const ifMatch = { 'If-Match': `"${mapping.version}"` };

  const refresh = () => queryClient.invalidateQueries({ queryKey: getListTestMappingsQueryKey() });
  const mutation = {
    // Someone else changed the mapping: show theirs, so the next attempt starts from it.
    onError: (problem: ApiProblem) => {
      if (problem.status === PRECONDITION_FAILED) void refresh();
    },
  };
  const propose = useProposeTestMapping({
    mutation: {
      ...mutation,
      onSuccess: () => {
        setEditing('none');
        onDone(t('done.proposed', { test }));
        void refresh();
      },
    },
  });
  const review = useReviewTestMapping({
    mutation: {
      ...mutation,
      onSuccess: (reviewed) => {
        setEditing('none');
        onDone(reviewed.status === 'approved' ? t('done.approved', { test }) : t('done.rejected', { test }));
        void refresh();
      },
    },
  });
  const busy = propose.isPending || review.isPending;
  const problem = latestProblem(propose, review);

  const startEditing = (next: Editing) => {
    propose.reset();
    review.reset();
    setEditing(next);
  };

  return (
    <>
      <TableRow>
        <TableCell>
          <div className="flex flex-col">
            <span className="font-medium">{mapping.labName}</span>
            <span className="font-mono text-sm text-muted-foreground">{mapping.labCode}</span>
          </div>
        </TableCell>
        <TableCell>
          <MappedTo mapping={mapping} />
        </TableCell>
        <TableCell>
          <div className="flex flex-wrap justify-end gap-2">
            {canApprove && mapping.status === 'proposed' ? (
              <>
                <Button
                  size="sm"
                  disabled={busy}
                  aria-label={t('actions.approveFor', { test })}
                  onClick={() => {
                    startEditing('none');
                    review.mutate({ mappingId: mapping.id, data: { decision: 'approve' }, headers: ifMatch });
                  }}
                >
                  {t('actions.approve')}
                </Button>
                <Button
                  size="sm"
                  variant="secondary"
                  disabled={busy}
                  aria-label={t('actions.rejectFor', { test })}
                  aria-expanded={editing === 'rejection'}
                  onClick={() => {
                    startEditing('rejection');
                  }}
                >
                  {t('actions.reject')}
                </Button>
              </>
            ) : null}
            {canPropose ? (
              <Button
                size="sm"
                variant="secondary"
                disabled={busy}
                aria-label={t('actions.proposeFor', { test })}
                aria-expanded={editing === 'proposal'}
                onClick={() => {
                  startEditing('proposal');
                }}
              >
                {t('actions.propose')}
              </Button>
            ) : null}
          </div>
        </TableCell>
      </TableRow>
      {editing === 'none' && problem === null ? null : (
        <TableRow>
          <TableCell colSpan={MAPPING_COLUMNS} className="bg-muted/40">
            <div className="flex flex-col gap-3">
              {problem === null ? null : <ProblemAlert problem={problem} />}
              {editing === 'proposal' ? (
                <BaseTestPicker
                  labName={test}
                  disabled={busy}
                  onCancel={() => {
                    startEditing('none');
                  }}
                  onPick={(baseTest) => {
                    propose.mutate({ mappingId: mapping.id, data: { baseTestCode: baseTest.code }, headers: ifMatch });
                  }}
                  onNone={() => {
                    propose.mutate({ mappingId: mapping.id, data: {}, headers: ifMatch });
                  }}
                />
              ) : null}
              {editing === 'rejection' ? (
                <RejectionForm
                  disabled={busy}
                  onCancel={() => {
                    startEditing('none');
                  }}
                  onReject={(note) => {
                    review.mutate({ mappingId: mapping.id, data: { decision: 'reject', note }, headers: ifMatch });
                  }}
                />
              ) : null}
            </div>
          </TableCell>
        </TableRow>
      )}
    </>
  );
}

function MappedTo({ mapping }: { mapping: TestMapping }) {
  const { t } = useTranslation('catalog');
  return (
    <div className="flex flex-col items-start gap-1">
      {mapping.baseTest !== undefined ? (
        <BaseTestDetails baseTest={mapping.baseTest} />
      ) : mapping.status === 'unmapped' ? null : (
        <span className="text-muted-foreground">{t('baseTest.none')}</span>
      )}
      {mapping.suggested ? <Badge tone="info">{t('suggested')}</Badge> : null}
      {mapping.status === 'approved' ? <Badge tone="success">{t('status.approved')}</Badge> : null}
      {mapping.reviewNote === undefined ? null : (
        <span className={mapping.status === 'rejected' ? 'text-sm text-danger' : 'text-sm text-muted-foreground'}>
          {mapping.status === 'rejected'
            ? t('reviewNote.rejected', { note: mapping.reviewNote })
            : t('reviewNote.approved', { note: mapping.reviewNote })}
        </span>
      )}
    </div>
  );
}

interface RejectionFormProps {
  onReject: (note: string) => void;
  onCancel: () => void;
  disabled: boolean;
}

/** Asks the pathologist why, because the lab admin needs the reason to correct the mapping. */
function RejectionForm({ onReject, onCancel, disabled }: RejectionFormProps) {
  const { t } = useTranslation(['catalog', 'common']);
  const id = useId();
  const field = useRef<HTMLTextAreaElement>(null);
  const [note, setNote] = useState('');
  const [missing, setMissing] = useState(false);

  // The form opens for this; keyboard and screen reader users land where they type.
  useEffect(() => {
    field.current?.focus();
  }, []);

  return (
    <form
      noValidate
      className="flex flex-col gap-3"
      onSubmit={(event) => {
        event.preventDefault();
        const reason = note.trim();
        setMissing(reason === '');
        if (reason !== '') onReject(reason);
      }}
    >
      <Field
        id={id}
        label={t('reject.reason')}
        hint={t('reject.hint')}
        error={missing ? t('reject.reasonRequired') : undefined}
        required
      >
        {(control) => (
          <Textarea
            {...control}
            ref={field}
            value={note}
            maxLength={MAX_NOTE_LENGTH}
            rows={2}
            className="max-w-xl"
            onChange={(event) => {
              setNote(event.target.value);
            }}
          />
        )}
      </Field>
      <div className="flex flex-wrap gap-2">
        <Button type="submit" variant="danger" size="sm" disabled={disabled}>
          {t('actions.confirmReject')}
        </Button>
        <Button variant="ghost" size="sm" onClick={onCancel}>
          {t('common:actions.cancel')}
        </Button>
      </div>
    </form>
  );
}

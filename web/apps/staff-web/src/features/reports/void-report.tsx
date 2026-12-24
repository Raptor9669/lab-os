import { ApiProblem, newIdempotencyKey } from '@labos/api-client';
import { getGetReportQueryKey, type ReportDetails, useVoidReport } from '@labos/api-client/reporting';
import { Alert, Button, Field, Textarea } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';

/** The longest reason the server takes (contract: ReportVoiding). */
const REASON_LENGTH = 500;

/**
 * Voiding a signed report that should never have been, such as one for the wrong patient (ADR-141),
 * for a signatory: why. Its links stop opening at once, and it is signed afresh once it is put right.
 */
export function VoidReport({ report }: { report: ReportDetails }) {
  const { t } = useTranslation('reporting');
  const headingId = useId();
  const [open, setOpen] = useState(false);
  return (
    <section aria-labelledby={headingId} className="flex flex-col gap-3">
      <h2 id={headingId} className="font-medium">
        {t('void.title')}
      </h2>
      <p className="max-w-prose text-sm text-muted-foreground">{t('void.intro')}</p>
      {open ? (
        <VoidForm
          report={report}
          onDone={() => {
            setOpen(false);
          }}
        />
      ) : (
        <Button
          variant="secondary"
          className="w-fit"
          onClick={() => {
            setOpen(true);
          }}
        >
          {t('void.start')}
        </Button>
      )}
    </section>
  );
}

function VoidForm({ report, onDone }: { report: ReportDetails; onDone: () => void }) {
  const { t } = useTranslation(['reporting', 'common']);
  const id = useId();
  const queryClient = useQueryClient();
  const [reason, setReason] = useState('');
  const [missing, setMissing] = useState(false);
  const [idempotencyKey] = useState(newIdempotencyKey);
  const voiding = useVoidReport({
    mutation: {
      onSuccess: (voided) => {
        // The visit's links and its tests' steps change with the report.
        void queryClient.invalidateQueries();
        queryClient.setQueryData(getGetReportQueryKey(report.id), voided);
        onDone();
      },
      onError: (error) => {
        if (error instanceof ApiProblem && error.errors.some((each) => each.field === 'reason')) setMissing(true);
      },
    },
  });
  const placed = voiding.error instanceof ApiProblem && voiding.error.errors.some((each) => each.field === 'reason');

  return (
    <form
      noValidate
      aria-label={t('void.title')}
      className="flex flex-col gap-4 rounded-md border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        const typed = reason.trim();
        setMissing(typed === '');
        if (typed === '') return;
        voiding.mutate({
          reportId: report.id,
          data: { reason: typed },
          headers: { 'Idempotency-Key': idempotencyKey },
        });
      }}
    >
      <Alert tone="warning">{t('void.warning')}</Alert>
      <Field
        id={`${id}-reason`}
        label={t('void.reason')}
        hint={t('void.reasonHint')}
        error={missing ? t('void.reasonRequired') : undefined}
        required
      >
        {(control) => (
          <Textarea
            {...control}
            value={reason}
            rows={3}
            maxLength={REASON_LENGTH}
            onChange={(event) => {
              setReason(event.target.value);
            }}
          />
        )}
      </Field>
      {voiding.error === null || placed ? null : <ProblemAlert problem={voiding.error} />}
      <div className="flex gap-3">
        <Button type="submit" variant="danger" disabled={voiding.isPending}>
          {voiding.isPending ? t('void.submitting') : t('void.submit')}
        </Button>
        <Button variant="secondary" disabled={voiding.isPending} onClick={onDone}>
          {t('common:actions.cancel')}
        </Button>
      </div>
    </form>
  );
}

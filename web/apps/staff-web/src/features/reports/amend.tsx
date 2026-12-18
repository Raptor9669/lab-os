import { ApiProblem, newIdempotencyKey } from '@labos/api-client';
import { getGetReportQueryKey, type ReportDetails, useAmendReport } from '@labos/api-client/reporting';
import { Alert, Button, Field, Textarea } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';

/** The longest reason the server takes (contract: NewAmendment). */
const REASON_LENGTH = 500;

/**
 * Reopening a signed report to amend it (ADR-073), for a signatory: why, and which tests go back to
 * the bench; none when only the visit's details were wrong. The signed version stands until the next
 * one is signed, which replaces it and goes to everyone who had it.
 */
export function AmendReport({ report }: { report: ReportDetails }) {
  const { t } = useTranslation('reporting');
  const headingId = useId();
  const [open, setOpen] = useState(false);
  return (
    <section aria-labelledby={headingId} className="flex flex-col gap-3">
      <h2 id={headingId} className="font-medium">
        {t('amend.title')}
      </h2>
      <p className="max-w-prose text-sm text-muted-foreground">{t('amend.intro')}</p>
      {open ? (
        <AmendForm
          report={report}
          onCancel={() => {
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
          {t('amend.start')}
        </Button>
      )}
    </section>
  );
}

function AmendForm({ report, onCancel }: { report: ReportDetails; onCancel: () => void }) {
  const { t } = useTranslation(['reporting', 'common']);
  const id = useId();
  const input = useRef<HTMLTextAreaElement>(null);
  const queryClient = useQueryClient();
  const [reason, setReason] = useState('');
  const [missing, setMissing] = useState(false);
  const [reopened, setReopened] = useState<string[]>([]);
  const amend = useAmendReport({
    mutation: {
      onSuccess: (amended) => {
        queryClient.setQueryData(getGetReportQueryKey(report.id), amended);
      },
      onError: (error) => {
        if (error instanceof ApiProblem && error.errors.some((each) => each.field === 'reason')) setMissing(true);
      },
    },
  });
  const placed = amend.error instanceof ApiProblem && amend.error.errors.some((each) => each.field === 'reason');
  const tests = report.tests.flatMap((test) =>
    test.validated && test.testResultId !== undefined ? [{ id: test.testResultId, name: test.name }] : [],
  );

  useEffect(() => {
    input.current?.focus();
  }, []);

  return (
    <form
      noValidate
      aria-label={t('amend.title')}
      className="flex flex-col gap-4 rounded-md border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        const typed = reason.trim();
        setMissing(typed === '');
        if (typed === '') return;
        amend.mutate({
          reportId: report.id,
          data: { reason: typed, testResultIds: reopened },
          headers: { 'Idempotency-Key': newIdempotencyKey() },
        });
      }}
    >
      <Field
        id={`${id}-reason`}
        label={t('amend.reason')}
        hint={t('amend.reasonHint')}
        error={missing ? t('amend.reasonRequired') : undefined}
        required
      >
        {(control) => (
          <Textarea
            {...control}
            ref={input}
            value={reason}
            rows={3}
            maxLength={REASON_LENGTH}
            onChange={(event) => {
              setReason(event.target.value);
            }}
          />
        )}
      </Field>
      <fieldset className="flex flex-col gap-2">
        <legend className="mb-1 font-medium">{t('amend.tests')}</legend>
        <p className="text-sm text-muted-foreground">{t('amend.testsHint')}</p>
        {tests.map((test) => (
          <label key={test.id} className="flex w-fit cursor-pointer items-center gap-3">
            <input
              type="checkbox"
              className="size-5 shrink-0 accent-primary"
              checked={reopened.includes(test.id)}
              onChange={(event) => {
                const checked = event.target.checked;
                setReopened((current) =>
                  checked ? [...current, test.id] : current.filter((each) => each !== test.id),
                );
              }}
            />
            {test.name}
          </label>
        ))}
      </fieldset>
      <Alert tone="warning">{t('amend.warning')}</Alert>
      {amend.error === null || placed ? null : <ProblemAlert problem={amend.error} />}
      <div className="flex gap-3">
        <Button type="submit" variant="danger" disabled={amend.isPending}>
          {amend.isPending ? t('amend.submitting') : t('amend.submit')}
        </Button>
        <Button variant="secondary" disabled={amend.isPending} onClick={onCancel}>
          {t('common:actions.cancel')}
        </Button>
      </div>
    </form>
  );
}

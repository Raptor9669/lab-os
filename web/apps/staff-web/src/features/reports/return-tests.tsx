import { newIdempotencyKey } from '@labos/api-client';
import { getGetReportQueryKey, type ReportDetails, useReturnReportTests } from '@labos/api-client/reporting';
import { Button, Field, Textarea } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';

/** The longest reason the server takes (contract: NewTestReturn). */
const REASON_LENGTH = 500;

/**
 * Sending a report's validated tests back to the bench before it is signed (ADR-101), for staff who
 * validate or sign: which tests, and why. The bench is shown the reason; nothing prints it.
 */
export function ReturnTests({ report }: { report: ReportDetails }) {
  const { t } = useTranslation('reporting');
  const headingId = useId();
  const [open, setOpen] = useState(false);
  const tests = report.tests.flatMap((test) =>
    test.validated && test.testResultId !== undefined ? [{ id: test.testResultId, name: test.name }] : [],
  );
  if (tests.length === 0) return null;
  return (
    <section aria-labelledby={headingId} className="flex flex-col gap-3">
      <h2 id={headingId} className="font-medium">
        {t('returnTests.title')}
      </h2>
      <p className="max-w-prose text-sm text-muted-foreground">{t('returnTests.intro')}</p>
      {open ? (
        <ReturnForm
          report={report}
          tests={tests}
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
          {t('returnTests.start')}
        </Button>
      )}
    </section>
  );
}

function ReturnForm({
  report,
  tests,
  onDone,
}: {
  report: ReportDetails;
  tests: { id: string; name: string }[];
  onDone: () => void;
}) {
  const { t } = useTranslation(['reporting', 'common']);
  const id = useId();
  const queryClient = useQueryClient();
  const [reason, setReason] = useState('');
  const [chosen, setChosen] = useState<string[]>([]);
  const [checked, setChecked] = useState(false);
  const sendBack = useReturnReportTests({
    mutation: {
      onSuccess: (returned) => {
        const reportKey = getGetReportQueryKey(report.id);
        queryClient.setQueryData(reportKey, returned);
        // The queue, the worklist and the tests' own screens each show them differently now.
        void queryClient.invalidateQueries({ predicate: (query) => query.queryKey[0] !== reportKey[0] });
        onDone();
      },
    },
  });
  const typed = reason.trim();

  return (
    <form
      noValidate
      aria-label={t('returnTests.title')}
      className="flex flex-col gap-4 rounded-md border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        setChecked(true);
        if (chosen.length === 0 || typed === '') return;
        sendBack.mutate({
          reportId: report.id,
          data: { reason: typed, testResultIds: chosen },
          headers: { 'Idempotency-Key': newIdempotencyKey() },
        });
      }}
    >
      <fieldset className="flex flex-col gap-2">
        <legend className="mb-1 font-medium">{t('returnTests.tests')}</legend>
        {tests.map((test) => (
          <label key={test.id} className="flex w-fit cursor-pointer items-center gap-3">
            <input
              type="checkbox"
              className="size-5 shrink-0 accent-primary"
              checked={chosen.includes(test.id)}
              onChange={(event) => {
                const ticked = event.target.checked;
                setChosen((current) => (ticked ? [...current, test.id] : current.filter((each) => each !== test.id)));
              }}
            />
            {test.name}
          </label>
        ))}
        {checked && chosen.length === 0 ? (
          <p role="alert" className="text-sm text-danger">
            {t('returnTests.testsRequired')}
          </p>
        ) : null}
      </fieldset>
      <Field
        id={`${id}-reason`}
        label={t('returnTests.reason')}
        hint={t('returnTests.reasonHint')}
        error={checked && typed === '' ? t('returnTests.reasonRequired') : undefined}
        required
      >
        {(control) => (
          <Textarea
            {...control}
            value={reason}
            rows={2}
            maxLength={REASON_LENGTH}
            onChange={(event) => {
              setReason(event.target.value);
            }}
          />
        )}
      </Field>
      {sendBack.error === null ? null : <ProblemAlert problem={sendBack.error} />}
      <div className="flex gap-3">
        <Button type="submit" disabled={sendBack.isPending}>
          {sendBack.isPending ? t('returnTests.submitting') : t('returnTests.submit')}
        </Button>
        <Button variant="secondary" disabled={sendBack.isPending} onClick={onDone}>
          {t('common:actions.cancel')}
        </Button>
      </div>
    </form>
  );
}

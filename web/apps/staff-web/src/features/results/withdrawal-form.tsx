import { ApiProblem } from '@labos/api-client';
import { type TestResultDetails, useWithdrawValues } from '@labos/api-client/results';
import { Button, Field, Textarea } from '@labos/ui';
import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';

/** The reason the server takes (server: ResultRules.withdrawalReason). */
const MIN_REASON = 3;
const MAX_REASON = 500;

interface WithdrawalFormProps {
  test: TestResultDetails;
  onWithdrawn: (test: TestResultDetails) => void;
  onCancel: () => void;
}

/**
 * Withdraws every value of [test], at the version seen, because they are another sample's
 * (REQ-RSLT-033): they stay in its history with the reason, and the test waits for its own.
 */
export function WithdrawalForm({ test, onWithdrawn, onCancel }: WithdrawalFormProps) {
  const { t } = useTranslation(['results', 'common']);
  const id = useId();
  const input = useRef<HTMLTextAreaElement>(null);
  const [reason, setReason] = useState('');
  const [missing, setMissing] = useState(false);
  const withdraw = useWithdrawValues({
    mutation: {
      onSuccess: onWithdrawn,
      onError: (error) => {
        if (error instanceof ApiProblem && error.errorFor('reason') !== undefined) setMissing(true);
      },
    },
  });
  const placed = withdraw.error instanceof ApiProblem && withdraw.error.errorFor('reason') !== undefined;

  useEffect(() => {
    input.current?.focus();
  }, []);

  return (
    <form
      noValidate
      aria-labelledby={`${id}-title`}
      className="flex flex-col gap-4 rounded-md border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        const typed = reason.trim();
        setMissing(typed.length < MIN_REASON);
        if (typed.length < MIN_REASON) return;
        withdraw.mutate({
          testResultId: test.id,
          data: { reason: typed },
          headers: { 'If-Match': `"${String(test.version)}"` },
        });
      }}
    >
      <h2 id={`${id}-title`} className="font-medium">
        {t('withdrawal.title', { test: test.testName })}
      </h2>
      <p className="text-sm text-muted-foreground">{t('withdrawal.intro')}</p>
      <Field
        id={`${id}-reason`}
        label={t('withdrawal.reason')}
        hint={t('withdrawal.reasonHint')}
        error={missing ? t('withdrawal.reasonRequired') : undefined}
        required
      >
        {(control) => (
          <Textarea
            {...control}
            ref={input}
            value={reason}
            rows={2}
            maxLength={MAX_REASON}
            onChange={(event) => {
              setReason(event.target.value);
            }}
          />
        )}
      </Field>
      {withdraw.error === null || placed ? null : <ProblemAlert problem={withdraw.error} />}
      <div className="flex gap-3">
        <Button type="submit" variant="danger" disabled={withdraw.isPending}>
          {withdraw.isPending ? t('withdrawal.saving') : t('withdrawal.confirm')}
        </Button>
        <Button variant="secondary" disabled={withdraw.isPending} onClick={onCancel}>
          {t('common:actions.cancel')}
        </Button>
      </div>
    </form>
  );
}

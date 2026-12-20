import { newIdempotencyKey } from '@labos/api-client';
import {
  type CoSigning,
  getGetReportQueryKey,
  type ReportDetails,
  useCancelCoSigning,
  useListCoSignatories,
} from '@labos/api-client/reporting';
import { formatDateTime } from '@labos/i18n';
import { Alert, Badge, Button, Field, Textarea } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { ProblemAlert } from '../../app/problem-alert';

/** How many colleagues a signatory may name (contract: NewSignBatch.coSignatories). */
const MAX_CO_SIGNATORIES = 2;
/** The contract's limit on the reason for cancelling. */
const REASON_LENGTH = 500;

interface CoSignatoryChooserProps {
  /** The colleagues chosen, in the order they take the departments left. */
  value: string[];
  onChange: (next: string[]) => void;
  /** Says so when no colleague can co-sign, where a report needs one; otherwise nothing is shown then. */
  explainNone?: boolean;
}

/**
 * The colleagues who co-sign the departments outside the signatory's subjects (REQ-REPT-032,
 * ADR-106). Whether one may co-sign a report is the signatory engine's to say when it is signed;
 * one a report doesn't need signs nothing of it.
 */
export function CoSignatoryChooser({ value, onChange, explainNone = false }: CoSignatoryChooserProps) {
  const { t } = useTranslation('reporting');
  const colleagues = useListCoSignatories();
  if (colleagues.isError) return <ProblemAlert problem={colleagues.error} onRetry={() => void colleagues.refetch()} />;
  if (colleagues.data === undefined) return null;
  if (colleagues.data.items.length === 0) {
    return explainNone ? <Alert tone="warning">{t('coSigning.chooser.none')}</Alert> : null;
  }
  return (
    <fieldset className="flex flex-col gap-2">
      <legend className="mb-1 font-medium">{t('coSigning.chooser.legend')}</legend>
      <p className="max-w-prose text-sm text-muted-foreground">{t('coSigning.chooser.hint')}</p>
      {colleagues.data.items.map((colleague) => {
        const ticked = value.includes(colleague.id);
        return (
          <label key={colleague.id} className="flex w-fit cursor-pointer items-center gap-3">
            <input
              type="checkbox"
              className="size-5 shrink-0 accent-primary"
              checked={ticked}
              disabled={!ticked && value.length >= MAX_CO_SIGNATORIES}
              onChange={(event) => {
                onChange(
                  event.target.checked ? [...value, colleague.id] : value.filter((each) => each !== colleague.id),
                );
              }}
            />
            <span>
              {colleague.name} <span className="text-sm text-muted-foreground">{colleague.qualifications}</span>
            </span>
          </label>
        );
      })}
    </fieldset>
  );
}

/** Who has signed a report being co-signed, and whom it waits for, each with the departments they sign for. */
export function CoSigningProgress({ coSigning }: { coSigning: CoSigning }) {
  const { t } = useTranslation(['reporting', 'catalog']);
  const clock = useLabClock();
  return (
    <ul className="flex flex-col gap-1">
      {coSigning.signatures.map((signature, position) => (
        // A co-signing names each signatory once, in the order the report prints them.
        <li key={position} className="flex flex-wrap items-center gap-2">
          <span className="font-medium">{signature.name}</span>
          <span className="text-sm text-muted-foreground">
            {signature.departments.map((department) => t(`catalog:tests.departments.${department}`)).join(', ')}
          </span>
          {signature.signedAt === undefined ? (
            <Badge tone="warning">{t('coSigning.waiting')}</Badge>
          ) : (
            <Badge tone="success">{t('coSigning.signedAt', { time: formatDateTime(signature.signedAt, clock) })}</Badge>
          )}
        </li>
      ))}
    </ul>
  );
}

/**
 * Cancels a report's co-signing, with a reason, as when a colleague named in it is away: the
 * signatures given are discarded and the report is signed afresh. For a signatory at its site.
 */
export function CancelCoSigning({ report }: { report: ReportDetails }) {
  const { t } = useTranslation(['reporting', 'common']);
  const id = useId();
  const queryClient = useQueryClient();
  const [open, setOpen] = useState(false);
  const [reason, setReason] = useState('');
  const [checked, setChecked] = useState(false);
  const cancel = useCancelCoSigning({
    mutation: {
      onSuccess: (cancelled) => {
        const reportKey = getGetReportQueryKey(report.id);
        queryClient.setQueryData(reportKey, cancelled);
        // The queue shows it as waiting for no one now.
        void queryClient.invalidateQueries({ predicate: (query) => query.queryKey[0] !== reportKey[0] });
      },
    },
  });
  const typed = reason.trim();

  if (!open) {
    return (
      <Button
        variant="secondary"
        className="w-fit"
        onClick={() => {
          setOpen(true);
        }}
      >
        {t('coSigning.cancel.start')}
      </Button>
    );
  }
  return (
    <form
      noValidate
      aria-label={t('coSigning.cancel.start')}
      className="flex flex-col gap-4 rounded-md border border-border p-4"
      onSubmit={(event) => {
        event.preventDefault();
        setChecked(true);
        if (typed === '') return;
        cancel.mutate({
          reportId: report.id,
          data: { reason: typed },
          headers: { 'Idempotency-Key': newIdempotencyKey() },
        });
      }}
    >
      <Alert tone="warning">{t('coSigning.cancel.warning')}</Alert>
      <Field
        id={`${id}-reason`}
        label={t('coSigning.cancel.reason')}
        error={checked && typed === '' ? t('coSigning.cancel.reasonRequired') : undefined}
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
      {cancel.error === null ? null : <ProblemAlert problem={cancel.error} />}
      <div className="flex gap-3">
        <Button type="submit" disabled={cancel.isPending}>
          {cancel.isPending ? t('coSigning.cancel.submitting') : t('coSigning.cancel.submit')}
        </Button>
        <Button
          variant="secondary"
          disabled={cancel.isPending}
          onClick={() => {
            setOpen(false);
          }}
        >
          {t('common:actions.cancel')}
        </Button>
      </div>
    </form>
  );
}

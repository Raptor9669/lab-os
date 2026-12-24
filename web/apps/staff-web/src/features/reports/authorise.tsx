import { newIdempotencyKey } from '@labos/api-client';
import { type SignBatch, useAuthoriseReports, useGetSignBatch } from '@labos/api-client/reporting';
import { formatDateTime } from '@labos/i18n';
import { Alert, Button } from '@labos/ui';
import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { ProblemAlert } from '../../app/problem-alert';

/** How often an open batch is asked about, while the signatory types their PIN in the helper. */
const POLL_MS = 2_000;

/** What the signing helper says when it doesn't sign a batch (contract: SignBatch.reason). */
const HELPER_REASONS = [
  'declined',
  'no_token',
  'certificate_not_found',
  'pin_refused',
  'token_failed',
  'expired',
  'not_a_report',
] as const;
type HelperReason = (typeof HELPER_REASONS)[number];

function isHelperReason(reason: string): reason is HelperReason {
  return (HELPER_REASONS as readonly string[]).includes(reason);
}

interface AuthoriseProps {
  /** The reports to sign, in one batch. */
  reports: string[];
  /** Why the button can't be used yet, when it can't. */
  disabled?: boolean;
  /** Sign the single report chosen as an interim, its other tests still to come (ADR-076). */
  interim?: boolean;
  /** The colleagues who co-sign the departments outside the signatory's subjects (ADR-106). */
  coSignatories?: string[];
  /** The batch closed: the reports have changed, so whoever shows them should read them again. */
  onClosed: (batch: SignBatch) => void;
}

/**
 * Authorises reports through the signatory's signing helper (REQ-REPT-010, ADR-049): the batch goes
 * to the helper, which asks for the token's PIN, and the checksum it shows beside the PIN is shown
 * here too, so the signatory can see the batch they sign is the one they chose. Then it follows the
 * batch until it closes.
 */
export function Authorise({
  reports,
  disabled = false,
  interim = false,
  coSignatories = [],
  onClosed,
}: AuthoriseProps) {
  const { t } = useTranslation('reporting');
  const [batch, setBatch] = useState<SignBatch>();
  const authorise = useAuthoriseReports({
    mutation: {
      onSuccess: (made) => {
        setBatch(made);
      },
    },
  });

  if (batch !== undefined) {
    return (
      <BatchProgress
        batch={batch}
        onClosed={onClosed}
        onAgain={() => {
          authorise.reset();
          setBatch(undefined);
        }}
      />
    );
  }
  return (
    <div className="flex flex-col gap-2">
      {authorise.error === null ? null : <ProblemAlert problem={authorise.error} />}
      <Button
        className="w-fit"
        disabled={disabled || reports.length === 0 || authorise.isPending}
        onClick={() => {
          authorise.mutate({
            data: {
              reports,
              ...(interim ? { interim } : {}),
              ...(coSignatories.length === 0 ? {} : { coSignatories }),
            },
            headers: { 'Idempotency-Key': newIdempotencyKey() },
          });
        }}
      >
        {authorise.isPending
          ? t('authorise.sending')
          : interim
            ? t('authorise.interim')
            : t('authorise.button', { count: reports.length })}
      </Button>
    </div>
  );
}

interface BatchProgressProps {
  batch: SignBatch;
  onClosed: (batch: SignBatch) => void;
  onAgain: () => void;
}

function BatchProgress({ batch: made, onClosed, onAgain }: BatchProgressProps) {
  const { t, i18n } = useTranslation(['reporting', 'common']);
  const clock = useLabClock();
  const followed = useGetSignBatch(made.id, {
    query: { refetchInterval: (query) => ((query.state.data ?? made).status === 'open' ? POLL_MS : false) },
  });
  const batch = followed.data ?? made;
  const told = useRef(false);

  useEffect(() => {
    if (batch.status !== 'open' && !told.current) {
      told.current = true;
      onClosed(batch);
    }
  }, [batch, onClosed]);

  if (batch.status === 'open') {
    return (
      <Alert tone="info" className="flex flex-col gap-2" aria-live="polite">
        <p className="font-medium">{t('authorise.open.title', { count: batch.reportCount })}</p>
        <p>{t('authorise.open.checksum')}</p>
        <p className="font-mono text-2xl font-semibold tracking-wider">{batch.checksum}</p>
        <p className="text-sm text-muted-foreground">
          {t('authorise.open.expires', { time: formatDateTime(batch.expiresAt, clock) })}
        </p>
        {followed.error === null ? null : <ProblemAlert problem={followed.error} />}
      </Alert>
    );
  }
  if (batch.status === 'completed') {
    return (
      <div className="flex flex-col gap-2" aria-live="polite">
        {batch.authorised.length === 0 ? null : (
          <Alert tone="success">{t('authorise.completed', { count: batch.authorised.length })}</Alert>
        )}
        {batch.awaitingCoSignature.length === 0 ? null : (
          <Alert tone="info">{t('authorise.awaitingCoSignature', { count: batch.awaitingCoSignature.length })}</Alert>
        )}
        {batch.changed.length === 0 ? null : (
          <Alert tone="warning">{t('authorise.changed', { count: batch.changed.length })}</Alert>
        )}
        <Button variant="secondary" className="w-fit" onClick={onAgain}>
          {batch.authorised.length + batch.awaitingCoSignature.length === 0
            ? t('authorise.again')
            : t('authorise.more')}
        </Button>
      </div>
    );
  }
  const reason = batch.reason ?? '';
  // Otherwise the problem's code, whose message the app knows by the same key as for any problem.
  const problemKey = `common:errors.${reason}`;
  const explained = isHelperReason(reason)
    ? t(`authorise.reasons.${reason}`)
    : i18n.exists(problemKey)
      ? t(problemKey as 'common:errors.fallback')
      : t('common:errors.fallback');
  return (
    <Alert tone="warning" className="flex flex-col gap-2" aria-live="polite">
      <p className="font-medium">{t(`authorise.closed.${batch.status}`)}</p>
      {reason === '' ? null : <p>{explained}</p>}
      <Button variant="secondary" className="w-fit" onClick={onAgain}>
        {t('authorise.again')}
      </Button>
    </Alert>
  );
}

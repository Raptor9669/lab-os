import { getListLegalHoldsQueryKey, type LegalHold, useReleaseLegalHold } from '@labos/api-client/platform';
import { formatDateTime } from '@labos/i18n';
import { Badge, Button, Field, Textarea } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { type SyntheticEvent, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { ProblemAlert } from '../../app/problem-alert';
import { MAX_REASON } from './hold-form';

interface HoldListProps {
  holds: readonly LegalHold[];
  /** What a hold on a kind of record is on, in the reader's language. */
  recordName: (scheduleKey: string) => string;
}

/** Legal holds, each with who placed it and why, and how it ended. */
export function HoldList({ holds, recordName }: HoldListProps) {
  const { t } = useTranslation('platform');
  const clock = useLabClock();
  return (
    <ul className="flex flex-col divide-y divide-border">
      {holds.map((hold) => (
        <li key={hold.id} className="flex flex-col gap-2 py-4 first:pt-0 last:pb-0">
          <p className="flex flex-wrap items-center gap-2 font-medium">
            {hold.patientId === undefined ? (
              recordName(hold.scheduleKey ?? '')
            ) : (
              <Link to="/patients/$patientId" params={{ patientId: hold.patientId }} className="font-mono underline">
                {hold.patientNumber}
              </Link>
            )}
            <Badge tone={hold.releasedAt === undefined ? 'warning' : 'neutral'}>
              {t(hold.releasedAt === undefined ? 'legalHolds.inForce' : 'legalHolds.released')}
            </Badge>
          </p>
          <p>{hold.reason}</p>
          {hold.reference === undefined ? null : <p>{t('legalHolds.reference', { reference: hold.reference })}</p>}
          <p className="text-sm text-muted-foreground">
            {t('legalHolds.placedBy', { name: hold.placedByName ?? '', at: formatDateTime(hold.placedAt, clock) })}
          </p>
          {hold.releasedAt === undefined ? (
            <Release hold={hold} />
          ) : (
            <p className="text-sm text-muted-foreground">
              {t('legalHolds.releasedBy', {
                name: hold.releasedByName ?? '',
                at: formatDateTime(hold.releasedAt, clock),
                reason: hold.releaseReason ?? '',
              })}
            </p>
          )}
        </li>
      ))}
    </ul>
  );
}

/** Releasing asks why, since the records it kept may then be deleted. */
function Release({ hold }: { hold: LegalHold }) {
  const { t } = useTranslation(['platform', 'common']);
  const queryClient = useQueryClient();
  const [open, setOpen] = useState(false);
  const [reason, setReason] = useState('');
  const release = useReleaseLegalHold({
    mutation: { onSuccess: () => queryClient.invalidateQueries({ queryKey: getListLegalHoldsQueryKey() }) },
  });
  if (!open) {
    return (
      <Button
        variant="secondary"
        size="sm"
        className="w-fit"
        onClick={() => {
          setOpen(true);
        }}
      >
        {t('legalHolds.release.start')}
      </Button>
    );
  }
  const submit = (event: SyntheticEvent) => {
    event.preventDefault();
    release.mutate({ holdId: hold.id, data: { reason: reason.trim() } });
  };
  return (
    <form className="flex max-w-xl flex-col gap-3" onSubmit={submit}>
      <Field
        id={`release-${hold.id}`}
        label={t('legalHolds.release.reason')}
        hint={t('legalHolds.release.hint')}
        required
      >
        {(control) => (
          <Textarea
            {...control}
            value={reason}
            maxLength={MAX_REASON}
            onChange={(event) => {
              setReason(event.target.value);
            }}
          />
        )}
      </Field>
      {release.error === null ? null : <ProblemAlert problem={release.error} />}
      <div className="flex gap-2">
        <Button type="submit" variant="primary" size="sm" disabled={reason.trim() === '' || release.isPending}>
          {t('legalHolds.release.submit')}
        </Button>
        <Button
          variant="ghost"
          size="sm"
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

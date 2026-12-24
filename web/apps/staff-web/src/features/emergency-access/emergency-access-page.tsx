import {
  type EmergencyAccess,
  getListEmergencyAccessesQueryKey,
  useListEmergencyAccesses,
  useReviewEmergencyAccess,
} from '@labos/api-client/platform';
import { formatDateTime } from '@labos/i18n';
import { Badge, Button, Card, CardContent, CardHeader, Field, Textarea } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { MoreRows } from '../../app/more-rows';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { EmergencyAccessPermissions } from './permissions';

/** As the server allows. */
const MAX_NOTE = 500;

export function EmergencyAccessPage() {
  const { t } = useTranslation('platform');
  useDocumentTitle(t('emergencyAccess.title'));
  return (
    <ScreenAccess permission={EmergencyAccessPermissions.review}>
      <EmergencyAccesses />
    </ScreenAccess>
  );
}

/** Restricted records opened in an emergency (ADR-116), those waiting for a review first. */
function EmergencyAccesses() {
  const { t } = useTranslation(['platform', 'common']);
  const accesses = useListEmergencyAccesses();
  return (
    <Card className="max-w-4xl">
      <CardHeader className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('emergencyAccess.title')}</h1>
        <p className="text-muted-foreground">{t('emergencyAccess.intro')}</p>
      </CardHeader>
      <CardContent>
        <MoreRows more={accesses.data?.more} />
        {accesses.isError ? (
          <ProblemAlert problem={accesses.error} onRetry={() => void accesses.refetch()} />
        ) : accesses.isPending ? (
          <p aria-busy className="text-muted-foreground">
            {t('common:status.loading')}
          </p>
        ) : accesses.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('emergencyAccess.empty')}</p>
        ) : (
          <ul className="flex flex-col divide-y divide-border">
            {accesses.data.items.map((access) => (
              <Access key={access.id} access={access} />
            ))}
          </ul>
        )}
      </CardContent>
    </Card>
  );
}

function Access({ access }: { access: EmergencyAccess }) {
  const { t } = useTranslation('platform');
  const clock = useLabClock();
  const status = access.justified === undefined ? 'waiting' : access.justified ? 'justified' : 'notJustified';
  return (
    <li className="flex flex-col gap-2 py-4 first:pt-0 last:pb-0">
      <p className="flex flex-wrap items-center gap-2 font-medium">
        {t(`emergencyAccess.kinds.${access.recordKind}`, { visit: access.visitNumber })}
        <Badge tone={TONES[status]}>{t(`emergencyAccess.${status}`)}</Badge>
      </p>
      <p>{access.reason}</p>
      <p className="text-sm text-muted-foreground">
        {t('emergencyAccess.openedBy', {
          name: access.openedByName ?? '',
          at: formatDateTime(access.openedAt, clock),
          until: formatDateTime(access.expiresAt, clock),
        })}
      </p>
      {access.reviewedAt === undefined ? null : (
        <p className="text-sm text-muted-foreground">
          {t('emergencyAccess.reviewedBy', {
            name: access.reviewedByName ?? '',
            at: formatDateTime(access.reviewedAt, clock),
            note: access.reviewNote ?? '',
          })}
        </p>
      )}
      {access.reviewable ? <Review access={access} /> : null}
      {access.reviewedAt === undefined && !access.reviewable ? (
        <p className="text-sm">{t('emergencyAccess.own')}</p>
      ) : null}
    </li>
  );
}

const TONES = { waiting: 'warning', justified: 'success', notJustified: 'danger' } as const;

function Review({ access }: { access: EmergencyAccess }) {
  const { t } = useTranslation('platform');
  const queryClient = useQueryClient();
  const [note, setNote] = useState('');
  const review = useReviewEmergencyAccess({
    mutation: { onSuccess: () => queryClient.invalidateQueries({ queryKey: getListEmergencyAccessesQueryKey() }) },
  });
  const decide = (justified: boolean) => {
    review.mutate({ accessId: access.id, data: { justified, note: note.trim() } });
  };
  const disabled = note.trim() === '' || review.isPending;
  return (
    <div className="flex max-w-xl flex-col gap-3">
      <Field id={`review-${access.id}`} label={t('emergencyAccess.review.note')} required>
        {(control) => (
          <Textarea
            {...control}
            value={note}
            maxLength={MAX_NOTE}
            onChange={(event) => {
              setNote(event.target.value);
            }}
          />
        )}
      </Field>
      {review.error === null ? null : <ProblemAlert problem={review.error} />}
      <div className="flex flex-wrap gap-2">
        <Button
          variant="primary"
          size="sm"
          disabled={disabled}
          onClick={() => {
            decide(true);
          }}
        >
          {t('emergencyAccess.review.justified')}
        </Button>
        <Button
          variant="secondary"
          size="sm"
          disabled={disabled}
          onClick={() => {
            decide(false);
          }}
        >
          {t('emergencyAccess.review.notJustified')}
        </Button>
      </div>
    </div>
  );
}

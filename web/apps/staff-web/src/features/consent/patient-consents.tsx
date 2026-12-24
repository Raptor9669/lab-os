import { type ConsentStatus, useGetPatientConsents } from '@labos/api-client/consent';
import { formatDateTime } from '@labos/i18n';
import { Alert, Badge, Button, Card, CardContent, CardHeader } from '@labos/ui';
import { Link } from '@tanstack/react-router';
import { useId } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { ProblemAlert } from '../../app/problem-alert';
import { useCan } from '../../app/session';
import { purposeTitles, useLatestNotice } from '../privacy-notice/latest-notice';
import { ConsentPermissions } from '../privacy-notice/permissions';

/** How each status stands out: a purpose never asked about is the one the desk should act on. */
export const statusTones = {
  given: 'success',
  declined: 'neutral',
  withdrawn: 'neutral',
  not_asked: 'warning',
} as const satisfies Record<ConsentStatus, string>;

/** What the patient has agreed to and declined, purpose by purpose, with ways to ask them again or withdraw. */
export function PatientConsents({ patientId }: { patientId: string }) {
  const { t, i18n } = useTranslation(['consent', 'common']);
  const titleId = useId();
  const clock = useLabClock();
  const consents = useGetPatientConsents(patientId);
  const notice = useLatestNotice();
  const canCapture = useCan(ConsentPermissions.captureConsent);
  // Titles in the staff's language; a purpose the latest notice no longer offers shows its code.
  const titles = purposeTitles(notice.status === 'published' ? notice.version : undefined, i18n.language);
  const lastCapture = consents.data?.lastCapture;
  const guardian = lastCapture?.guardian;

  return (
    <Card aria-labelledby={titleId}>
      <CardHeader>
        <h2 id={titleId} className="text-lg font-semibold">
          {t('consents.title')}
        </h2>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {consents.isError ? (
          <ProblemAlert problem={consents.error} />
        ) : notice.status === 'failed' ? (
          <ProblemAlert problem={notice.problem} />
        ) : consents.isPending || notice.status === 'loading' ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : notice.status === 'unpublished' ? (
          <p className="text-muted-foreground">{t('notice.none')}</p>
        ) : (
          <>
            <dl className="flex flex-col divide-y divide-border">
              {consents.data.purposes.map((each) => (
                <div key={each.purpose} className="flex flex-wrap items-baseline justify-between gap-x-4 gap-y-1 py-2">
                  <dt>{titles.get(each.purpose) ?? each.purpose}</dt>
                  <dd className="flex flex-wrap items-baseline gap-x-3">
                    {each.since === undefined || each.noticeVersion === undefined ? null : (
                      <span className="text-sm text-muted-foreground">
                        {t('consents.since', { date: formatDateTime(each.since, clock), version: each.noticeVersion })}
                      </span>
                    )}
                    {each.onOtherRecord ? (
                      <span className="text-sm text-muted-foreground">{t('consents.onOtherRecord')}</span>
                    ) : null}
                    <Badge tone={statusTones[each.status]}>{t(`consents.status.${each.status}`)}</Badge>
                  </dd>
                </div>
              ))}
            </dl>
            {lastCapture === undefined ? null : (
              <p className="text-sm text-muted-foreground">
                {t('consents.lastCapture', {
                  date: formatDateTime(lastCapture.capturedAt, clock),
                  lastFour: lastCapture.mobileLastFour,
                })}
              </p>
            )}
            {guardian === undefined ? null : (
              <p className="text-sm text-muted-foreground">
                {t('guardian.chose', {
                  name: guardian.name,
                  relationship: t(`guardian.relationship.${guardian.relationship}`),
                })}
              </p>
            )}
            {consents.data.child && lastCapture !== undefined && guardian === undefined ? (
              <Alert tone="warning">{t('guardian.missing')}</Alert>
            ) : null}
            {!consents.data.child && guardian !== undefined ? <Alert tone="info">{t('guardian.adult')}</Alert> : null}
            {canCapture ? (
              <div className="flex flex-wrap gap-2">
                <Button asChild variant="secondary" className="w-fit">
                  <Link to="/patients/$patientId/consent" params={{ patientId }}>
                    {lastCapture === undefined ? t('consents.ask') : t('consents.askAgain')}
                  </Link>
                </Button>
                <Button asChild variant="secondary" className="w-fit">
                  <Link to="/patients/$patientId/consent/phone" params={{ patientId }}>
                    {t('consents.askOnPhone')}
                  </Link>
                </Button>
                {consents.data.purposes.some((each) => each.status === 'given') ? (
                  <Button asChild variant="ghost" className="w-fit">
                    <Link to="/patients/$patientId/consent/withdraw" params={{ patientId }}>
                      {t('consents.withdraw')}
                    </Link>
                  </Button>
                ) : null}
              </div>
            ) : null}
          </>
        )}
      </CardContent>
    </Card>
  );
}

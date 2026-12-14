import { useGetNoticeVersion } from '@labos/api-client/consent';
import { formatDate, formatDateTime } from '@labos/i18n';
import { Card, CardContent, CardHeader } from '@labos/ui';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { ProblemAlert } from '../../app/problem-alert';
import { NoticeDocument } from './notice-document';
import { PATIENT_NOTICE } from './permissions';

/** A published version of the lab's notice, exactly as patients are shown it, with where its text came from. */
export function PublishedVersion({ number }: { number: number }) {
  const { t } = useTranslation(['consent', 'common']);
  const clock = useLabClock();
  const version = useGetNoticeVersion(PATIENT_NOTICE, number);

  if (version.isPending) return <p className="text-muted-foreground">{t('common:status.loading')}</p>;
  if (version.isError) return <ProblemAlert problem={version.error} onRetry={() => void version.refetch()} />;
  const { approval } = version.data;
  return (
    <Card>
      <CardHeader className="flex flex-col gap-1">
        <p className="font-semibold">{t('notice.version', { number })}</p>
        <p className="text-sm text-muted-foreground">
          {t('notice.published', { date: formatDateTime(version.data.publishedAt, clock) })}
        </p>
        <p className="text-sm text-muted-foreground">
          {t('notice.approval', {
            templateVersion: version.data.templateVersion,
            approvedBy: approval.approvedBy,
            approvedOn: formatDate(approval.approvedOn),
          })}
        </p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {/* A new version starts in its first language again. */}
        <NoticeDocument key={number} texts={version.data.texts} />
        <p className="text-xs break-all text-muted-foreground">
          {t('notice.contentHash', { hash: version.data.contentHash })}
        </p>
      </CardContent>
    </Card>
  );
}

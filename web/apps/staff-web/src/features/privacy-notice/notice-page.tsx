import { getGetNoticeQueryKey, type NoticeVersionSummary, useGetNotice } from '@labos/api-client/consent';
import { formatDateTime } from '@labos/i18n';
import { Alert, Badge, Button } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { ConsentPermissions, PATIENT_NOTICE } from './permissions';
import { PublishPanel } from './publish-panel';
import { PublishedVersion } from './published-version';

export function PrivacyNoticePage() {
  const { t } = useTranslation('consent');
  useDocumentTitle(t('page.title'));
  return (
    <ScreenAccess permission={ConsentPermissions.viewNotice}>
      <PrivacyNotice />
    </ScreenAccess>
  );
}

interface Outcome {
  tone: 'success' | 'warning';
  text: string;
}

/**
 * The lab's privacy notice for patients (implementation guide §22.8): its latest version, or any
 * earlier one, as patients were shown it. The lab admin publishes the next version.
 */
function PrivacyNotice() {
  const { t } = useTranslation(['consent', 'common']);
  const queryClient = useQueryClient();
  const canPublish = useCan(ConsentPermissions.publishNotice);
  // The records of processing are generated from the notice, so they open from it.
  const canKeepRecords = useCan(ConsentPermissions.manageProcessing);
  const canViewCoverage = useCan(ConsentPermissions.viewCoverage);
  const notice = useGetNotice(PATIENT_NOTICE);
  const [chosen, setChosen] = useState<number>();
  const [publishing, setPublishing] = useState(false);
  const [outcome, setOutcome] = useState<Outcome>();
  const outcomeRef = useRef<HTMLDivElement>(null);
  const latest = notice.data?.version ?? 0;
  const shown = chosen ?? latest;

  // The publish panel closes; the outcome takes the focus its button had.
  useEffect(() => {
    if (outcome !== undefined) outcomeRef.current?.focus();
  }, [outcome]);

  const finish = (next: Outcome) => {
    setPublishing(false);
    setChosen(undefined);
    setOutcome(next);
  };

  return (
    <div className="flex flex-col gap-6">
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div className="flex max-w-prose flex-col gap-1">
          <h1 className="text-xl font-semibold">{t('page.title')}</h1>
          <p className="text-muted-foreground">{t('page.intro')}</p>
        </div>
        <div className="flex flex-wrap gap-3">
          {canViewCoverage ? (
            <Button asChild variant="secondary">
              <Link to="/consent-coverage">{t('coverage.title')}</Link>
            </Button>
          ) : null}
          {canKeepRecords ? (
            <Button asChild variant="secondary">
              <Link to="/processing-record">{t('processing.title')}</Link>
            </Button>
          ) : null}
          {canPublish && notice.isSuccess && !publishing ? (
            <Button
              onClick={() => {
                setOutcome(undefined);
                setPublishing(true);
              }}
            >
              {latest === 0 ? t('publish.first') : t('publish.next')}
            </Button>
          ) : null}
        </div>
      </div>
      {outcome === undefined ? null : (
        <Alert ref={outcomeRef} tabIndex={-1} tone={outcome.tone} className="outline-none">
          {outcome.text}
        </Alert>
      )}
      {notice.isPending ? (
        <p className="text-muted-foreground">{t('common:status.loading')}</p>
      ) : notice.isError ? (
        <ProblemAlert problem={notice.error} onRetry={() => void notice.refetch()} />
      ) : (
        <>
          {publishing ? (
            <PublishPanel
              notice={notice.data}
              onPublished={(version) => {
                finish({ tone: 'success', text: t('publish.done', { number: version.number }) });
              }}
              onStale={() => {
                finish({ tone: 'warning', text: t('publish.stale') });
                void queryClient.invalidateQueries({ queryKey: getGetNoticeQueryKey(PATIENT_NOTICE) });
              }}
              onCancel={() => {
                setPublishing(false);
              }}
            />
          ) : null}
          {latest === 0 ? (
            <p className="text-muted-foreground">{t('notice.none')}</p>
          ) : (
            <div className="grid items-start gap-6 lg:grid-cols-[minmax(0,1fr)_18rem]">
              <PublishedVersion number={shown} />
              <VersionHistory versions={notice.data.versions} shown={shown} onShow={setChosen} />
            </div>
          )}
        </>
      )}
    </div>
  );
}

interface VersionHistoryProps {
  /** Newest first. */
  versions: NoticeVersionSummary[];
  shown: number;
  onShow: (number: number) => void;
}

function VersionHistory({ versions, shown, onShow }: VersionHistoryProps) {
  const { t } = useTranslation('consent');
  const clock = useLabClock();
  const titleId = useId();
  return (
    <section aria-labelledby={titleId} className="flex flex-col gap-2">
      <h2 id={titleId} className="text-sm font-semibold">
        {t('history.title')}
      </h2>
      <ul className="flex flex-col gap-1">
        {versions.map((version, index) => (
          <li key={version.number}>
            <Button
              size="sm"
              variant={version.number === shown ? 'secondary' : 'ghost'}
              aria-pressed={version.number === shown}
              className="h-auto w-full justify-start py-1.5 text-left"
              onClick={() => {
                onShow(version.number);
              }}
            >
              {t('history.item', { number: version.number, date: formatDateTime(version.publishedAt, clock) })}
              {index === 0 ? (
                <>
                  {' '}
                  <Badge>{t('history.latest')}</Badge>
                </>
              ) : null}
            </Button>
          </li>
        ))}
      </ul>
    </section>
  );
}

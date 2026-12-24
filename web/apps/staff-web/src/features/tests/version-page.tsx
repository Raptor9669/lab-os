import { useGetTest, useGetTestVersion } from '@labos/api-client/catalog';
import { Card, CardContent, CardHeader } from '@labos/ui';
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { testVersionRoute } from '../../app/router';
import { ScreenAccess } from '../../app/screen-access';
import { TESTS_FEATURE } from '../catalogue/permissions';
import { TestPermissions } from './permissions';
import { StatusBadge, VersionView } from './version-view';

export function TestVersionPage() {
  return (
    <ScreenAccess feature={TESTS_FEATURE} readable permission={TestPermissions.view}>
      <OneVersion />
    </ScreenAccess>
  );
}

/** One version of a test as it was approved, rejected or drafted, for audits. */
function OneVersion() {
  const { t } = useTranslation(['catalog', 'common']);
  const { testId, versionNumber } = testVersionRoute.useParams();
  const number = Number(versionNumber);
  const test = useGetTest(testId);
  const version = useGetTestVersion(testId, number);
  const title = `${test.data?.code ?? ''} · ${t('tests.versionNumber', { number })}`;
  useDocumentTitle(title);

  if (version.isError) return <ProblemAlert problem={version.error} onRetry={() => void version.refetch()} />;
  if (version.isPending) {
    return (
      <p aria-busy className="text-muted-foreground">
        {t('common:status.loading')}
      </p>
    );
  }
  return (
    <div className="flex max-w-5xl flex-col gap-4">
      <Link
        to="/tests/$testId"
        params={{ testId }}
        className="w-fit text-sm text-primary underline-offset-4 hover:underline"
      >
        {t('common:actions.back')}
      </Link>
      <Card>
        <CardHeader className="flex flex-row flex-wrap items-center gap-3">
          <h1 className="text-xl font-semibold">{title}</h1>
          <StatusBadge status={version.data.status} />
        </CardHeader>
        <CardContent>
          <VersionView version={version.data} />
        </CardContent>
      </Card>
    </div>
  );
}

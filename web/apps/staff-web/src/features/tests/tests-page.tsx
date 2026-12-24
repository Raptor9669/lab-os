import { useListTests } from '@labos/api-client/catalog';
import { Badge, Button, Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@labos/ui';
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { TESTS_FEATURE } from '../catalogue/permissions';
import { TestPermissions } from './permissions';
import { StatusBadge } from './version-view';

export function TestsPage() {
  const { t } = useTranslation('catalog');
  useDocumentTitle(t('tests.title'));
  return (
    <ScreenAccess feature={TESTS_FEATURE} readable permission={TestPermissions.view}>
      <TestList />
    </ScreenAccess>
  );
}

/** The lab's tests by code, each with its active version and any draft waiting for the pathologist. */
function TestList() {
  const { t } = useTranslation(['catalog', 'common']);
  const canEdit = useCan(TestPermissions.edit);
  const tests = useListTests();

  return (
    <div className="flex flex-col gap-6">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex max-w-3xl flex-col gap-1">
          <h1 className="text-xl font-semibold">{t('tests.title')}</h1>
          <p className="text-muted-foreground">{t('tests.intro')}</p>
        </div>
        {canEdit ? (
          <Button asChild variant="secondary">
            <Link to="/tests/new">{t('tests.new')}</Link>
          </Button>
        ) : null}
      </header>
      {tests.isError ? (
        <ProblemAlert problem={tests.error} onRetry={() => void tests.refetch()} />
      ) : tests.isPending ? (
        <p aria-busy className="text-muted-foreground">
          {t('common:status.loading')}
        </p>
      ) : tests.data.items.length === 0 ? (
        <p className="text-muted-foreground">{t('tests.empty')}</p>
      ) : (
        <Table>
          <TableHead>
            <tr>
              <TableHeader>{t('tests.columns.code')}</TableHeader>
              <TableHeader>{t('tests.columns.name')}</TableHeader>
              <TableHeader>{t('tests.columns.active')}</TableHeader>
              <TableHeader>{t('tests.columns.draft')}</TableHeader>
            </tr>
          </TableHead>
          <TableBody>
            {tests.data.items.map((test) => (
              <TableRow key={test.id}>
                <TableCell>
                  <Link
                    to="/tests/$testId"
                    params={{ testId: test.id }}
                    className="font-medium text-primary underline-offset-4 hover:underline"
                  >
                    {test.code}
                  </Link>
                </TableCell>
                <TableCell>
                  {test.name}{' '}
                  {test.retired === true ? <Badge tone="neutral">{t('tests.retirement.badge')}</Badge> : null}
                </TableCell>
                <TableCell>
                  {test.activeVersion === undefined ? (
                    <span className="text-muted-foreground">{t('tests.noActive')}</span>
                  ) : (
                    t('tests.versionNumber', { number: test.activeVersion })
                  )}
                </TableCell>
                <TableCell>
                  {test.draftStatus === undefined ? null : <StatusBadge status={test.draftStatus} />}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
    </div>
  );
}

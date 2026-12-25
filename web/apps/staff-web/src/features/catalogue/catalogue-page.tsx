import {
  getListTestMappingsQueryKey,
  listTestMappings,
  type MappingCounts,
  MappingStatus,
} from '@labos/api-client/catalog';
import { useOutcome } from '@labos/api-client/outcomes';
import { Alert, Badge, Button, Table, TableBody, TableHead, TableHeader } from '@labos/ui';
import { useInfiniteQuery } from '@tanstack/react-query';
import { useEffect, useRef } from 'react';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useRememberedState } from '../../app/screen-memory';
import { useCan } from '../../app/session';
import { ImportPanel } from './import-panel';
import { MappingRow } from './mapping-row';
import { CatalogPermissions, TESTS_FEATURE } from './permissions';

const PAGE_SIZE = 50;
const STATUSES = Object.values(MappingStatus);

export function CataloguePage() {
  const { t } = useTranslation('catalog');
  useDocumentTitle(t('page.title'));
  return (
    <ScreenAccess feature={TESTS_FEATURE} permission={CatalogPermissions.view}>
      <TestCatalogue />
    </ScreenAccess>
  );
}

/**
 * The lab's tests, by status, with what each maps to in the base catalogue (implementation guide
 * §22.9). The pathologist starts with the proposals waiting for them; everyone else with the tests
 * still to map.
 */
function TestCatalogue() {
  const { t } = useTranslation(['catalog', 'common']);
  const canImport = useCan(CatalogPermissions.import);
  const canApprove = useCan(CatalogPermissions.approve);
  const [status, setStatus] = useRememberedState<MappingStatus>(
    'catalogue.status',
    canApprove ? MappingStatus.proposed : MappingStatus.unmapped,
  );
  const [notice, setNotice] = useOutcome();
  const noticeRef = useRef<HTMLDivElement>(null);

  const mappings = useInfiniteQuery({
    queryKey: [...getListTestMappingsQueryKey({ status }), 'pages'],
    queryFn: ({ pageParam, signal }) =>
      listTestMappings(
        { status, limit: PAGE_SIZE, ...(pageParam === undefined ? {} : { cursor: pageParam }) },
        { signal },
      ),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (page) => page.nextCursor,
  });
  const counts = mappings.data?.pages[0]?.counts;
  const items = mappings.data?.pages.flatMap((page) => page.items) ?? [];
  const noTests = counts !== undefined && STATUSES.every((each) => counts[each] === 0);

  // A decided mapping leaves the list it was in; the notice takes the focus its button had.
  useEffect(() => {
    if (notice !== undefined) noticeRef.current?.focus();
  }, [notice]);

  return (
    <div className="flex flex-col gap-6">
      <div className="flex flex-col gap-1">
        <h1 className="text-xl font-semibold">{t('page.title')}</h1>
        <p className="text-muted-foreground">{t('page.intro')}</p>
      </div>
      {canImport ? <ImportPanel /> : null}
      {notice === undefined ? null : (
        <Alert ref={noticeRef} tabIndex={-1} tone="success" className="outline-none">
          {notice}
        </Alert>
      )}
      <StatusFilter
        value={status}
        counts={counts}
        onChange={(next) => {
          setStatus(next);
          setNotice(undefined);
        }}
      />
      <section aria-busy={mappings.isFetching} className="flex flex-col gap-4">
        {mappings.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : mappings.isError ? (
          <ProblemAlert problem={mappings.error} onRetry={() => void mappings.refetch()} />
        ) : items.length === 0 ? (
          <p className="text-muted-foreground">{noTests ? t('empty.noTests') : t(`empty.${status}`)}</p>
        ) : (
          <>
            <Table>
              <TableHead>
                <tr>
                  <TableHeader>{t('columns.labTest')}</TableHeader>
                  <TableHeader>{t('columns.baseTest')}</TableHeader>
                  <TableHeader className="text-right">{t('columns.actions')}</TableHeader>
                </tr>
              </TableHead>
              <TableBody>
                {items.map((mapping) => (
                  <MappingRow key={mapping.id} mapping={mapping} onDone={setNotice} />
                ))}
              </TableBody>
            </Table>
            {mappings.hasNextPage ? (
              <Button
                variant="secondary"
                className="w-fit"
                disabled={mappings.isFetchingNextPage}
                onClick={() => void mappings.fetchNextPage()}
              >
                {mappings.isFetchingNextPage ? t('common:status.loading') : t('common:actions.showMore')}
              </Button>
            ) : null}
          </>
        )}
      </section>
    </div>
  );
}

interface StatusFilterProps {
  value: MappingStatus;
  counts: MappingCounts | undefined;
  onChange: (status: MappingStatus) => void;
}

function StatusFilter({ value, counts, onChange }: StatusFilterProps) {
  const { t } = useTranslation('catalog');
  return (
    <div role="group" aria-label={t('filter.label')} className="flex flex-wrap gap-2">
      {STATUSES.map((each) => (
        <Button
          key={each}
          size="sm"
          variant={each === value ? 'primary' : 'secondary'}
          aria-pressed={each === value}
          onClick={() => {
            onChange(each);
          }}
        >
          {t(`status.${each}`)}
          {counts === undefined ? null : (
            <>
              {' '}
              <Badge>{counts[each]}</Badge>
            </>
          )}
        </Button>
      ))}
    </div>
  );
}

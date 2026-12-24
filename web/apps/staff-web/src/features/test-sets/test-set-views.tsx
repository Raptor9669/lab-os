import type { ApiProblem } from '@labos/api-client';
import { Alert, Badge, Button, Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@labos/ui';
import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';
import type { TestSet, TestSetKind } from './test-set';

interface TestSetListProps {
  kind: TestSetKind;
  /** The lab's packages or panels, by code; absent until they load. */
  items: readonly TestSet[] | undefined;
  error: ApiProblem | null;
  onRetry: () => void;
  /** The link to make one, for staff who may. */
  newLink: ReactNode;
  linkTo: (item: TestSet) => ReactNode;
}

/** The lab's packages or panels by code, each with its tests. */
export function TestSetList({ kind, items, error, onRetry, newLink, linkTo }: TestSetListProps) {
  const { t } = useTranslation(['catalog', 'common']);
  const words = `${kind}s` as const;
  return (
    <div className="flex flex-col gap-6">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex max-w-3xl flex-col gap-1">
          <h1 className="text-xl font-semibold">{t(`${words}.title`)}</h1>
          <p className="text-muted-foreground">{t(`${words}.intro`)}</p>
        </div>
        {newLink}
      </header>
      {error !== null ? (
        <ProblemAlert problem={error} onRetry={onRetry} />
      ) : items === undefined ? (
        <p aria-busy className="text-muted-foreground">
          {t('common:status.loading')}
        </p>
      ) : items.length === 0 ? (
        <p className="text-muted-foreground">{t(`${words}.empty`)}</p>
      ) : (
        <Table>
          <TableHead>
            <tr>
              <TableHeader>{t(`${words}.columns.code`)}</TableHeader>
              <TableHeader>{t(`${words}.columns.name`)}</TableHeader>
              <TableHeader>{t(`${words}.columns.tests`)}</TableHeader>
              <TableHeader>{t(`${words}.columns.status`)}</TableHeader>
            </tr>
          </TableHead>
          <TableBody>
            {items.map((item) => (
              <TableRow key={item.id}>
                <TableCell className="font-medium">{linkTo(item)}</TableCell>
                <TableCell>{item.name}</TableCell>
                <TableCell>{item.tests.map((test) => test.code).join(', ')}</TableCell>
                <TableCell>
                  <TestSetStatusBadge kind={kind} set={item} />
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
    </div>
  );
}

interface TestSetDetailProps {
  kind: TestSetKind;
  set: TestSet;
  /** Opens the form to change it; absent when the viewer may not, or it is open. */
  onChange?: () => void;
  /** The form, while it is open. */
  form: ReactNode;
  notice?: string;
}

/** A package's or panel's tests, each at its active version, and the admin's changes to it. */
export function TestSetDetail({ kind, set, onChange, form, notice }: TestSetDetailProps) {
  const { t } = useTranslation('catalog');
  const words = `${kind}s` as const;
  return (
    <>
      <header className="flex flex-wrap items-start justify-between gap-3">
        <div className="flex max-w-3xl flex-col gap-1">
          <h1 className="flex items-center gap-3 text-xl font-semibold">
            {set.name}
            <TestSetStatusBadge kind={kind} set={set} />
          </h1>
          <p className="font-mono text-muted-foreground">{set.code}</p>
        </div>
        {onChange === undefined ? null : (
          <Button variant="secondary" onClick={onChange}>
            {t(`${words}.change`)}
          </Button>
        )}
      </header>
      {form}
      {notice === undefined ? null : <Alert tone="success">{notice}</Alert>}
      <p className="max-w-prose text-sm text-muted-foreground">{t(`${words}.use`)}</p>
      <Table>
        <TableHead>
          <tr>
            <TableHeader>{t(`${words}.columns.code`)}</TableHeader>
            <TableHeader>{t(`${words}.columns.test`)}</TableHeader>
          </tr>
        </TableHead>
        <TableBody>
          {set.tests.map((test) => (
            <TableRow key={test.testId}>
              <TableCell className="font-medium">{test.code}</TableCell>
              <TableCell>
                {test.name ?? <span className="text-warning">{t(`${words}.noActiveVersion`)}</span>}
              </TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </>
  );
}

/** In use, retired, or active but not orderable because a test lost its approved version. */
function TestSetStatusBadge({ kind, set }: { kind: TestSetKind; set: TestSet }) {
  const { t } = useTranslation('catalog');
  const words = `${kind}s` as const;
  if (set.status === 'retired') return <Badge tone="neutral">{t(`${words}.status.retired`)}</Badge>;
  return set.orderable ? (
    <Badge tone="success">{t(`${words}.status.active`)}</Badge>
  ) : (
    <Badge tone="warning">{t(`${words}.status.notOrderable`)}</Badge>
  );
}

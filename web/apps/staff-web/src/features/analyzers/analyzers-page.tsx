import { type Analyzer, type AnalyzerStatus, useListAnalyzers } from '@labos/api-client/instruments';
import {
  Alert,
  Badge,
  type BadgeProps,
  Button,
  Card,
  CardContent,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@labos/ui';
import { Link, useNavigate } from '@tanstack/react-router';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { AnalyzerForm } from './analyzer-form';
import { ANALYZERS_FEATURE, AnalyzerPermissions } from './permissions';

export const ANALYZER_TONES: Record<AnalyzerStatus, NonNullable<BadgeProps['tone']>> = {
  validating: 'warning',
  live: 'success',
  retired: 'neutral',
};

export function AnalyzersPage() {
  const { t } = useTranslation('instruments');
  useDocumentTitle(t('analyzers.title'));
  return (
    <ScreenAccess feature={ANALYZERS_FEATURE} permission={AnalyzerPermissions.view}>
      <Analyzers />
    </ScreenAccess>
  );
}

/** The lab's analyzers at the user's sites (ADR-043), and the way to add one. */
function Analyzers() {
  const { t } = useTranslation(['instruments', 'common']);
  const navigate = useNavigate();
  const canManage = useCan(AnalyzerPermissions.manage);
  const canResolve = useCan(AnalyzerPermissions.resolveResults);
  const [adding, setAdding] = useState(false);
  const analyzers = useListAnalyzers();

  return (
    <div className="flex flex-col gap-6">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex max-w-3xl flex-col gap-1">
          <h1 className="text-xl font-semibold">{t('analyzers.title')}</h1>
          <p className="text-muted-foreground">{t('analyzers.intro')}</p>
        </div>
        <div className="flex gap-3">
          {canResolve ? (
            <Button variant="secondary" asChild>
              <Link to="/analyzers/unmatched">{t('unmatched.title')}</Link>
            </Button>
          ) : null}
          {canManage && !adding ? (
            <Button
              onClick={() => {
                setAdding(true);
              }}
            >
              {t('analyzers.add')}
            </Button>
          ) : null}
        </div>
      </header>
      {adding ? (
        <AnalyzerForm
          onCancel={() => {
            setAdding(false);
          }}
          onSaved={(added) => {
            void navigate({ to: '/analyzers/$analyzerId', params: { analyzerId: added.id } });
          }}
        />
      ) : null}
      {analyzers.isError ? (
        <ProblemAlert problem={analyzers.error} onRetry={() => void analyzers.refetch()} />
      ) : analyzers.isPending ? (
        <p aria-busy className="text-muted-foreground">
          {t('common:status.loading')}
        </p>
      ) : analyzers.data.items.length === 0 ? (
        <Alert tone="info">{t('analyzers.empty')}</Alert>
      ) : (
        <Card>
          <CardContent>
            <AnalyzerTable analyzers={analyzers.data.items} />
          </CardContent>
        </Card>
      )}
    </div>
  );
}

function AnalyzerTable({ analyzers }: { analyzers: Analyzer[] }) {
  const { t } = useTranslation('instruments');
  return (
    <Table>
      <TableHead>
        <tr>
          <TableHeader>{t('analyzers.columns.name')}</TableHeader>
          <TableHeader>{t('analyzers.columns.model')}</TableHeader>
          <TableHeader>{t('analyzers.columns.link')}</TableHeader>
          <TableHeader>{t('analyzers.columns.status')}</TableHeader>
        </tr>
      </TableHead>
      <TableBody>
        {analyzers.map((analyzer) => (
          <TableRow key={analyzer.id}>
            <TableCell>
              <Link
                to="/analyzers/$analyzerId"
                params={{ analyzerId: analyzer.id }}
                className="text-primary hover:underline"
              >
                {analyzer.name}
              </Link>
            </TableCell>
            <TableCell>{`${analyzer.make} ${analyzer.model}`}</TableCell>
            <TableCell className="font-mono text-sm">
              {t(`analyzers.links.${analyzer.link.mode}`, {
                host: analyzer.link.host,
                port: analyzer.link.serial?.port ?? analyzer.link.port,
                baudRate: analyzer.link.serial?.baudRate,
              })}
            </TableCell>
            <TableCell>
              <Badge tone={ANALYZER_TONES[analyzer.status]}>{t(`analyzers.status.${analyzer.status}`)}</Badge>
            </TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  );
}

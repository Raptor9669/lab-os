import { type Mis, useGetMis } from '@labos/api-client/analytics';
import { formatDate, formatNumber, formatRupees, formatShare, formatSignedRupees } from '@labos/i18n';
import {
  Card,
  CardContent,
  CardHeader,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@labos/ui';
import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '../../app/hooks';
import { lastDays, type Period, PeriodForm } from '../../app/period-form';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useRememberedState } from '../../app/screen-memory';
import { useFormatDuration } from './duration';
import { AnalyticsPermissions, MIS_FEATURE } from './permissions';
import { SiteSelect } from './site-select';

/** The longest period MIS covers (server: MisPeriod.MAX_DAYS). */
const MAX_DAYS = 93;
const DEFAULT_DAYS = 7;

/**
 * Basic MIS (ADR-086): a site's registrations, collections, pending reports, turnaround, rejections,
 * critical calls and the lab's QC violations over a period, counted from its own records (REQ-ANLY-002).
 */
export function MisPage() {
  const { t } = useTranslation(['analytics', 'common']);
  useDocumentTitle(t('mis.title'));
  const [siteId, setSiteId] = useRememberedState('analytics.mis.site', '');
  const [period, setPeriod] = useRememberedState<Period>('analytics.mis.period', lastDays(DEFAULT_DAYS));
  const mis = useGetMis({ siteId, ...period }, { query: { enabled: siteId !== '' } });
  return (
    <ScreenAccess feature={MIS_FEATURE} permission={AnalyticsPermissions.viewMis}>
      <div className="flex max-w-5xl flex-col gap-6">
        <header className="flex flex-col gap-2">
          <h1 className="text-xl font-semibold">{t('mis.title')}</h1>
          <p className="max-w-prose text-muted-foreground">{t('mis.intro')}</p>
        </header>
        <div className="flex flex-wrap items-end gap-4">
          <SiteSelect siteId={siteId} onChange={setSiteId} />
          <PeriodForm period={period} onChange={setPeriod} maxDays={MAX_DAYS} />
        </div>
        {mis.isError ? (
          <ProblemAlert problem={mis.error} onRetry={() => void mis.refetch()} />
        ) : mis.data === undefined ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : (
          <Figures mis={mis.data} />
        )}
      </div>
    </ScreenAccess>
  );
}

function Figures({ mis }: { mis: Mis }) {
  const { t } = useTranslation('analytics');
  return (
    <>
      <Section title={t('mis.pending.title')}>
        <Counts
          counts={[
            [t('mis.pending.awaitingResults'), mis.pendingReports.awaitingResults],
            [t('mis.pending.awaitingSignature'), mis.pendingReports.awaitingSignature],
            [t('mis.pending.beingAmended'), mis.pendingReports.beingAmended],
          ]}
        />
      </Section>
      <Registrations mis={mis} />
      <Collections mis={mis} />
      <Turnaround mis={mis} />
      <PatientTurnaround mis={mis} />
      <Rejections mis={mis} />
      <Section title={t('mis.critical.title')}>
        <Counts
          counts={[
            [t('mis.critical.opened'), mis.criticalCalls.opened],
            [t('mis.critical.calledInTime'), mis.criticalCalls.calledInTime],
            [t('mis.critical.calledLate'), mis.criticalCalls.calledLate],
            [t('mis.critical.openPastDue'), mis.criticalCalls.openPastDue],
          ]}
        />
      </Section>
      <Section title={t('mis.qc.title')} intro={t('mis.qc.intro')}>
        <Counts
          counts={[
            [t('mis.qc.raised'), mis.qcViolations.raised],
            [t('mis.qc.resolved'), mis.qcViolations.resolved],
          ]}
        />
      </Section>
    </>
  );
}

function Section({ title, intro, children }: { title: string; intro?: string; children: ReactNode }) {
  return (
    <Card aria-label={title}>
      <CardHeader>
        <h2 className="text-lg font-semibold">{title}</h2>
        {intro === undefined ? null : <p className="max-w-prose text-sm text-muted-foreground">{intro}</p>}
      </CardHeader>
      <CardContent>{children}</CardContent>
    </Card>
  );
}

function Counts({ counts }: { counts: [string, number][] }) {
  return (
    <dl className="grid grid-cols-2 gap-4 sm:grid-cols-4">
      {counts.map(([label, count]) => (
        <div key={label} className="flex flex-col gap-1">
          <dt className="text-sm text-muted-foreground">{label}</dt>
          <dd className="text-2xl font-semibold tabular-nums">{formatNumber(count)}</dd>
        </div>
      ))}
    </dl>
  );
}

function None() {
  const { t } = useTranslation('analytics');
  return <p className="text-muted-foreground">{t('mis.none')}</p>;
}

function Registrations({ mis }: { mis: Mis }) {
  const { t } = useTranslation('analytics');
  const routine = mis.registrations.reduce((sum, day) => sum + day.routine, 0);
  const urgent = mis.registrations.reduce((sum, day) => sum + day.urgent, 0);
  return (
    <Section title={t('mis.registrations.title')}>
      {mis.registrations.length === 0 ? (
        <None />
      ) : (
        <Table>
          <TableHead>
            <tr>
              <TableHeader>{t('mis.registrations.day')}</TableHeader>
              <TableHeader className="text-right">{t('priority.routine')}</TableHeader>
              <TableHeader className="text-right">{t('priority.urgent')}</TableHeader>
              <TableHeader className="text-right">{t('mis.total')}</TableHeader>
            </tr>
          </TableHead>
          <TableBody>
            {mis.registrations.map((day) => (
              <TableRow key={day.day}>
                <TableCell>{formatDate(day.day)}</TableCell>
                <TableCell className="text-right tabular-nums">{formatNumber(day.routine)}</TableCell>
                <TableCell className="text-right tabular-nums">{formatNumber(day.urgent)}</TableCell>
                <TableCell className="text-right tabular-nums">{formatNumber(day.routine + day.urgent)}</TableCell>
              </TableRow>
            ))}
            <TableRow className="font-semibold">
              <TableCell>{t('mis.total')}</TableCell>
              <TableCell className="text-right tabular-nums">{formatNumber(routine)}</TableCell>
              <TableCell className="text-right tabular-nums">{formatNumber(urgent)}</TableCell>
              <TableCell className="text-right tabular-nums">{formatNumber(routine + urgent)}</TableCell>
            </TableRow>
          </TableBody>
        </Table>
      )}
    </Section>
  );
}

function Collections({ mis }: { mis: Mis }) {
  const { t } = useTranslation('analytics');
  const taken = mis.collections.reduce((sum, method) => sum + method.takenPaise, 0);
  const refunded = mis.collections.reduce((sum, method) => sum + method.refundedPaise, 0);
  return (
    <Section title={t('mis.collections.title')}>
      {mis.collections.length === 0 ? (
        <None />
      ) : (
        <Table>
          <TableHead>
            <tr>
              <TableHeader>{t('mis.collections.method')}</TableHeader>
              <TableHeader className="text-right">{t('mis.collections.taken')}</TableHeader>
              <TableHeader className="text-right">{t('mis.collections.refunded')}</TableHeader>
              <TableHeader className="text-right">{t('mis.collections.net')}</TableHeader>
            </tr>
          </TableHead>
          <TableBody>
            {mis.collections.map((method) => (
              <TableRow key={method.method}>
                <TableCell>{t(`mis.collections.methods.${method.method}`)}</TableCell>
                <TableCell className="text-right tabular-nums">{formatRupees(method.takenPaise)}</TableCell>
                <TableCell className="text-right tabular-nums">{formatRupees(method.refundedPaise)}</TableCell>
                <TableCell className="text-right tabular-nums">
                  {formatSignedRupees(method.takenPaise - method.refundedPaise)}
                </TableCell>
              </TableRow>
            ))}
            <TableRow className="font-semibold">
              <TableCell>{t('mis.total')}</TableCell>
              <TableCell className="text-right tabular-nums">{formatRupees(taken)}</TableCell>
              <TableCell className="text-right tabular-nums">{formatRupees(refunded)}</TableCell>
              <TableCell className="text-right tabular-nums">{formatSignedRupees(taken - refunded)}</TableCell>
            </TableRow>
          </TableBody>
        </Table>
      )}
    </Section>
  );
}

function Turnaround({ mis }: { mis: Mis }) {
  const { t } = useTranslation('analytics');
  const formatDuration = useFormatDuration();
  return (
    <Section title={t('mis.turnaround.title')} intro={t('mis.turnaround.intro')}>
      {mis.turnaround.length === 0 ? (
        <None />
      ) : (
        <Table>
          <TableHead>
            <tr>
              <TableHeader>{t('tat.columns.test')}</TableHeader>
              <TableHeader>{t('tat.columns.priority')}</TableHeader>
              <TableHeader className="text-right">{t('mis.turnaround.authorised')}</TableHeader>
              <TableHeader className="text-right">{t('mis.turnaround.withinTarget')}</TableHeader>
              <TableHeader className="text-right">{t('mis.turnaround.medianLab')}</TableHeader>
              <TableHeader className="text-right">{t('mis.turnaround.p90Lab')}</TableHeader>
              <TableHeader className="text-right">{t('mis.turnaround.medianTransport')}</TableHeader>
            </tr>
          </TableHead>
          <TableBody>
            {mis.turnaround.map((row) => (
              <TableRow key={`${row.test.code}-${row.priority}`}>
                <TableCell>
                  {row.test.name} <span className="text-muted-foreground">{row.test.code}</span>
                </TableCell>
                <TableCell>{t(`priority.${row.priority}`)}</TableCell>
                <TableCell className="text-right tabular-nums">{formatNumber(row.authorised)}</TableCell>
                <TableCell className="text-right tabular-nums">
                  {formatNumber(row.withinTarget)} ({formatShare(row.withinTarget, row.authorised)})
                </TableCell>
                <TableCell className="text-right">{formatDuration(row.medianLabMinutes)}</TableCell>
                <TableCell className="text-right">{formatDuration(row.p90LabMinutes)}</TableCell>
                <TableCell className="text-right">{formatDuration(row.medianTransportMinutes)}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
    </Section>
  );
}

function PatientTurnaround({ mis }: { mis: Mis }) {
  const { t } = useTranslation('analytics');
  const formatDuration = useFormatDuration();
  return (
    <Section title={t('mis.patient.title')} intro={t('mis.patient.intro')}>
      {mis.patientTurnaround.length === 0 ? (
        <None />
      ) : (
        <Table>
          <TableHead>
            <tr>
              <TableHeader>{t('tat.columns.priority')}</TableHeader>
              <TableHeader className="text-right">{t('mis.patient.registered')}</TableHeader>
              <TableHeader className="text-right">{t('mis.patient.delivered')}</TableHeader>
              <TableHeader className="text-right">{t('mis.patient.median')}</TableHeader>
            </tr>
          </TableHead>
          <TableBody>
            {mis.patientTurnaround.map((row) => (
              <TableRow key={row.priority}>
                <TableCell>{t(`priority.${row.priority}`)}</TableCell>
                <TableCell className="text-right tabular-nums">{formatNumber(row.registered)}</TableCell>
                <TableCell className="text-right tabular-nums">{formatNumber(row.delivered)}</TableCell>
                <TableCell className="text-right">
                  {row.medianMinutes === undefined ? '—' : formatDuration(row.medianMinutes)}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
    </Section>
  );
}

function Rejections({ mis }: { mis: Mis }) {
  const { t } = useTranslation(['analytics', 'specimen']);
  return (
    <Section title={t('mis.rejections.title')}>
      {mis.rejections.length === 0 ? (
        <None />
      ) : (
        <Table>
          <TableHead>
            <tr>
              <TableHeader>{t('mis.rejections.reason')}</TableHeader>
              <TableHeader className="text-right">{t('mis.rejections.count')}</TableHeader>
            </tr>
          </TableHead>
          <TableBody>
            {mis.rejections.map((row) => (
              <TableRow key={row.reason}>
                <TableCell>{t(`specimen:reasons.${row.reason}`, { defaultValue: row.reason })}</TableCell>
                <TableCell className="text-right tabular-nums">{formatNumber(row.count)}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
    </Section>
  );
}

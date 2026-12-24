import { type OrderItem, useGetVisit, type Visit } from '@labos/api-client/orders';
import { formatDateTime, formatRupees, todayInIst } from '@labos/i18n';
import {
  Alert,
  Badge,
  Card,
  CardContent,
  CardHeader,
  cn,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@labos/ui';
import { Link, useParams, useRouterState } from '@tanstack/react-router';
import { Fragment, type ReactNode, useEffect, useRef } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan, useIncludes, useReadable } from '../../app/session';
import { BILLS_FEATURE, BillPermissions } from '../bills/permissions';
import { VisitBill } from '../bills/visit-bill';
import { usePatientFormat } from '../patients/format';
import { REPORTS_FEATURE, ReportPermissions } from '../reports/permissions';
import { VisitReport } from '../reports/visit-report';
import { SAMPLES_FEATURE, SamplePermissions } from '../samples/permissions';
import { VisitSamples } from '../samples/visit-samples';
import { groupByPackage } from './package-groups';
import { VISITS_FEATURE, VisitPermissions } from './permissions';
import { doctorName } from '../practitioners/practitioner-form';
import { VisitPrescriptions } from '../prescriptions/visit-prescriptions';
import { PregnancyAnswerText, PregnancyCorrections } from './pregnancy-corrections';
import { RateCardCorrections } from './rate-card-corrections';
import { ReferrerCorrections } from './referrer-corrections';
import { TestCancellation } from './test-cancellation';
import { ageOn } from './visit-format';
import { needsPreparation, Preparation } from './preparation';
import { VisitSlip } from './visit-slip';
import { VisitPatientMoves } from './visit-patient-moves';

export function VisitPage() {
  const { visitId } = useParams({ from: '/visits/$visitId' });
  return (
    <ScreenAccess feature={VISITS_FEATURE} readable permission={VisitPermissions.view}>
      <VisitRecord visitId={visitId} />
    </ScreenAccess>
  );
}

function VisitRecord({ visitId }: { visitId: string }) {
  const { t } = useTranslation(['orders', 'pricing', 'common']);
  const visit = useGetVisit(visitId);
  const made = useRouterState({ select: (state) => state.location.state.visitMade });
  const billsIncluded = useReadable(BILLS_FEATURE);
  const canViewBills = useCan(BillPermissions.view) && billsIncluded;
  const samplesIncluded = useIncludes(SAMPLES_FEATURE);
  const canViewSamples = useCan(SamplePermissions.view) && samplesIncluded;
  const reportsIncluded = useReadable(REPORTS_FEATURE);
  const canDeliverReports = useCan(ReportPermissions.deliver) && reportsIncluded;
  useDocumentTitle(visit.data?.number ?? t('common:status.loading'));

  return visit.isError ? (
    <ProblemAlert problem={visit.error} onRetry={() => void visit.refetch()} />
  ) : visit.isPending ? (
    <p aria-busy className="text-muted-foreground">
      {t('common:status.loading')}
    </p>
  ) : (
    <>
      <VisitSlip visit={visit.data} />
      <div className="mt-4 flex flex-col gap-4 print:hidden">
        {made === true ? <Alert tone="success">{t('visit.made', { number: visit.data.number })}</Alert> : null}
        <VisitDetails visit={visit.data} />
        <VisitPrescriptions visitId={visit.data.id} />
        {canViewSamples ? (
          <VisitSamples
            visitId={visit.data.id}
            siteId={visit.data.site.id}
            backEntered={visit.data.backEntry !== undefined}
          />
        ) : null}
        {canViewBills ? (
          <VisitBill
            visitId={visit.data.id}
            subtotalPaise={visit.data.totalPaise}
            testCodes={visit.data.items.filter((item) => item.status !== 'cancelled').map((item) => item.testCode)}
          />
        ) : null}
        {canDeliverReports ? <VisitReport visitId={visit.data.id} /> : null}
      </div>
    </>
  );
}

/** The visit as it was made: who the patient was then, where, and each test at its price. */
function VisitDetails({ visit }: { visit: Visit }) {
  const { t } = useTranslation(['orders', 'pricing', 'common']);
  const format = usePatientFormat();
  const clock = useLabClock();
  const heading = useRef<HTMLHeadingElement>(null);
  const madeAt = formatDateTime(visit.createdAt, clock);
  const age = ageOn(visit.patient.birthDate, todayInIst(new Date(visit.createdAt)));
  const grouped = groupByPackage(visit.items, visit.packages);

  useEffect(() => {
    heading.current?.focus();
  }, [visit.id]);

  return (
    <Card className="max-w-4xl">
      <CardHeader>
        <h1 ref={heading} tabIndex={-1} className="text-xl font-semibold outline-none">
          {t('visit.title', { number: visit.number })}
        </h1>
      </CardHeader>
      <CardContent className="flex flex-col gap-6">
        <dl className="grid gap-x-6 gap-y-4 sm:grid-cols-2">
          <Detail term={t('visit.patient')}>
            <Link
              to="/patients/$patientId"
              params={{ patientId: visit.patient.id }}
              className="text-primary underline-offset-4 hover:underline"
            >
              {visit.patient.fullName}
            </Link>{' '}
            <span className="font-mono text-sm text-muted-foreground">{visit.patient.number}</span>
          </Detail>
          <Detail term={t('visit.sexAge')}>
            {format.sex(visit.patient.sex)}, {format.age(age, 'long')}
          </Detail>
          {visit.patient.pregnant === undefined ? null : (
            <Detail term={t('visit.pregnant')}>
              <PregnancyAnswerText answer={visit.patient} />
            </Detail>
          )}
          <Detail term={t('visit.site')}>{visit.site.name}</Detail>
          <Detail term={t('visit.rateCard')}>
            {visit.rateCard === undefined
              ? t('visit.walkIn')
              : t('visit.onCard', { name: visit.rateCard.name, kind: t(`pricing:cards.kinds.${visit.rateCard.kind}`) })}
          </Detail>
          {visit.rateCard?.reference === undefined ? null : (
            <Detail term={visit.rateCard.referenceLabel ?? t('visit.reference')}>
              <span className="font-mono">{visit.rateCard.reference}</span>
            </Detail>
          )}
          {visit.referringDoctor === undefined ? null : (
            <Detail term={t('visit.referredBy')}>{doctorName(visit.referringDoctor)}</Detail>
          )}
          {visit.backEntry === undefined ? null : (
            <Detail term={t('visit.backEntry.term')}>
              {t('visit.backEntry.occurred', { time: formatDateTime(visit.backEntry.occurredAt, clock) })}
              {visit.backEntry.paperReference === undefined ? null : (
                <>
                  {' '}
                  <span className="font-mono text-sm">{visit.backEntry.paperReference}</span>
                </>
              )}{' '}
              <Badge tone={visit.backEntry.reviewed ? 'success' : 'warning'}>
                {t(visit.backEntry.reviewed ? 'visit.backEntry.reviewed' : 'visit.backEntry.awaiting')}
              </Badge>
            </Detail>
          )}
          <Detail term={t('visit.priority')}>{t(`priority.${visit.priority}`)}</Detail>
          <Detail term={t('visit.madeAt')}>
            {visit.createdBy === undefined ? madeAt : t('visit.madeBy', { time: madeAt, name: visit.createdBy })}
          </Detail>
        </dl>
        <VisitPatientMoves visit={visit} />
        <ReferrerCorrections visit={visit} />
        <RateCardCorrections visit={visit} />
        <PregnancyCorrections visit={visit} />
        <section aria-labelledby={`${visit.id}-tests`} className="flex flex-col gap-2">
          <h2 id={`${visit.id}-tests`} className="font-medium">
            {t('visit.tests')}
          </h2>
          {visit.testingWithdrawnAt === undefined ? null : (
            <Alert tone="warning">
              {t('visit.testingWithdrawn', { time: formatDateTime(visit.testingWithdrawnAt, clock) })}
            </Alert>
          )}
          <Table>
            <TableHead>
              <tr>
                <TableHeader>{t('visit.columns.code')}</TableHeader>
                <TableHeader>{t('visit.columns.name')}</TableHeader>
                <TableHeader>{t('visit.columns.status')}</TableHeader>
                <TableHeader className="text-right">{t('visit.columns.price')}</TableHeader>
              </tr>
            </TableHead>
            <TableBody>
              {grouped.singles.map((item) => (
                <ItemRow key={item.id} item={item} />
              ))}
              {grouped.groups.map(({ pkg, items }) => (
                <Fragment key={pkg.line}>
                  <TableRow>
                    <TableCell className="font-medium">{pkg.code}</TableCell>
                    <TableCell>
                      {pkg.name} <Badge tone="info">{t('visit.package')}</Badge>
                    </TableCell>
                    <TableCell />
                    <TableCell className="text-right tabular-nums">{formatRupees(pkg.amountPaise)}</TableCell>
                  </TableRow>
                  {items.map((item) => (
                    <ItemRow key={item.id} item={item} inPackage />
                  ))}
                </Fragment>
              ))}
              <TableRow>
                <TableHeader scope="row" colSpan={3}>
                  {t('visit.total')}
                </TableHeader>
                <TableCell className="text-right font-medium tabular-nums">{formatRupees(visit.totalPaise)}</TableCell>
              </TableRow>
            </TableBody>
          </Table>
          <VisitPanels visit={visit} />
          <TestCancellation visit={visit} />
        </section>
      </CardContent>
    </Card>
  );
}

/** The panels the visit has every test of: the report prints each one's tests under its name (ADR-113). */
function VisitPanels({ visit }: { visit: Visit }) {
  const { t } = useTranslation('orders');
  if (visit.panels === undefined || visit.panels.length === 0) return null;
  return (
    <p className="text-sm text-muted-foreground">
      {t('visit.panels')}
      {visit.panels.map((panel) => (
        <span key={panel.line} className="block">
          {t('visit.panelTests', {
            name: panel.name,
            codes: visit.items
              .filter((item) => item.panelLine === panel.line)
              .map((item) => item.testCode)
              .join(', '),
          })}
        </span>
      ))}
    </p>
  );
}

/** A test of the visit; one in a package sits beneath it, its price in the package's. */
function ItemRow({ item, inPackage = false }: { item: OrderItem; inPackage?: boolean }) {
  const { t } = useTranslation('orders');
  return (
    <TableRow>
      <TableCell className={inPackage ? 'pl-8' : 'font-medium'}>{item.testCode}</TableCell>
      <TableCell>
        {item.testName}
        {needsPreparation(item) ? (
          <span className="block text-sm text-muted-foreground">
            <Preparation test={item} />
          </span>
        ) : null}
      </TableCell>
      <TableCell>
        <Badge tone="neutral">{t(`itemStatus.${item.status}`)}</Badge>
        {item.sentOutTo === undefined ? null : (
          <span className="block text-sm text-muted-foreground">{t('visit.sentOutTo', { lab: item.sentOutTo })}</span>
        )}
        {item.cancelReason === undefined ? null : (
          <span className="block text-sm text-muted-foreground">
            {t(item.withdrawn === true ? 'cancellation.withdrawn' : 'cancellation.because', {
              reason: item.cancelReason,
            })}
          </span>
        )}
      </TableCell>
      <TableCell
        className={cn('text-right tabular-nums', item.status === 'cancelled' && 'text-muted-foreground line-through')}
      >
        {item.amountPaise === undefined ? (
          <span className="text-muted-foreground">{t('visit.inPackage')}</span>
        ) : (
          formatRupees(item.amountPaise)
        )}
      </TableCell>
    </TableRow>
  );
}

function Detail({ term, children }: { term: string; children: ReactNode }) {
  return (
    <div className="flex flex-col gap-1">
      <dt className="text-sm text-muted-foreground">{term}</dt>
      <dd>{children}</dd>
    </div>
  );
}

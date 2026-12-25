import {
  getGetReportPreviewUrl,
  getGetReportVersionLetterheadCopyUrl,
  getGetReportVersionMarkedCopyUrl,
  getGetReportQueryKey,
  getGetReportVersionPdfUrl,
  type ReportDetails,
  type ReportSigning,
  type ReportTest,
  type ReportVersion,
  type SigningBlock,
  useGetReport,
} from '@labos/api-client/reporting';
import { formatDateTime, todayInIst } from '@labos/i18n';
import {
  Alert,
  Badge,
  Button,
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
import { useQueryClient } from '@tanstack/react-query';
import { Link, useParams } from '@tanstack/react-router';
import { type ReactNode, useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { ConnectPermissions } from '../lab-connect/permissions';
import { OpenInEmergency } from '../emergency-access/open-in-emergency';
import { usePatientFormat } from '../patients/format';
import { FLAG_TONES, formatRange } from '../results/result-format';
import { SitePermissions } from '../sites/permissions';
import { ReflexNotice } from '../results/reflex-notice';
import { VisitPermissions } from '../visits/permissions';
import { ageOn } from '../visits/visit-format';
import { AmendReport, CallOffAmendment } from './amend';
import { ReturnTests } from './return-tests';
import { Authorise } from './authorise';
import { CancelCoSigning, CoSignatoryChooser, CoSigningProgress } from './co-signing';
import { REPORTS_FEATURE, ReportPermissions } from './permissions';
import { ReportDelivery } from './report-delivery';
import { REPORT_STATUS_TONES } from './report-format';
import { SignatoryComment } from './signatory-comment';
import { VoidReport } from './void-report';

/** How often the screen asks again while the report is a draft, so tests show as the bench validates them. */
const REFRESH_MS = 30_000;

/** How each version's card and badge look: only the current one is one to rely on. */
const VERSION_ALERTS = { authorised: 'success', superseded: 'info', voided: 'danger' } as const;
const VERSION_BADGES = { authorised: 'success', superseded: 'neutral', voided: 'danger' } as const;

export function ReportPage() {
  const { t } = useTranslation('reporting');
  useDocumentTitle(t('report.title'));
  return (
    <ScreenAccess feature={REPORTS_FEATURE} readable permission={ReportPermissions.view}>
      <ReportScreen />
    </ScreenAccess>
  );
}

function ReportScreen() {
  const { t } = useTranslation(['reporting', 'common']);
  const { reportId } = useParams({ from: '/reports/$reportId' });
  const report = useGetReport(reportId, {
    query: { refetchInterval: (query) => (query.state.data?.status === 'draft' ? REFRESH_MS : false) },
  });
  if (report.isError) return <ProblemAlert problem={report.error} onRetry={() => void report.refetch()} />;
  if (report.isPending)
    return (
      <p aria-busy className="text-muted-foreground">
        {t('common:status.loading')}
      </p>
    );
  return <ReportCard report={report.data} onSigned={() => void report.refetch()} />;
}

/**
 * A visit's report as it stands (ADR-046): its patient, each validated test with its values, the tests
 * still at the bench, what the site has yet to give for it, and a watermarked preview of the PDF; once
 * authorised, the signed version instead (ADR-048).
 */
function ReportCard({ report, onSigned }: { report: ReportDetails; onSigned: () => void }) {
  const { t } = useTranslation('reporting');
  const titleId = useId();
  const clock = useLabClock();
  const format = usePatientFormat();
  const canViewVisit = useCan(VisitPermissions.view);
  const canDeliver = useCan(ReportPermissions.deliver);
  const canAmend = useCan(ReportPermissions.amend);
  const canReturnTests = useCan(ReportPermissions.returnTests);
  const canAuthorise = useCan(ReportPermissions.authorise);
  const queryClient = useQueryClient();
  // With a signed interim in force and no amendment under way, a test goes back only by amending (ADR-101).
  const testsReturnable = report.interimVersion === undefined || report.amendment !== undefined;
  const firstCollected = report.tests
    .flatMap((test) => (test.collectedAt === undefined ? [] : [test.collectedAt]))
    .sort()
    .at(0);
  const age = ageOn(
    report.patient.birthDate,
    todayInIst(firstCollected === undefined ? new Date() : new Date(firstCollected)),
  );

  return (
    <Card aria-labelledby={titleId} className="max-w-5xl">
      <CardHeader className="flex flex-col gap-3">
        <div className="flex flex-wrap items-center gap-3">
          <h1 id={titleId} className="text-xl font-semibold">
            {t('report.heading', { patient: report.patient.name })}
          </h1>
          <Badge tone={REPORT_STATUS_TONES[report.status]}>{t(`status.${report.status}`)}</Badge>
        </div>
        <dl className="grid gap-x-6 gap-y-3 sm:grid-cols-3">
          <Detail term={t('report.details.patient')}>
            {report.patient.name}{' '}
            <span className="font-mono text-sm text-muted-foreground">{report.patient.number}</span>
          </Detail>
          <Detail term={t('report.details.sexAndAge')}>{format.sexAndAge(report.patient.sex, age)}</Detail>
          <Detail term={t('report.details.visit')}>
            {canViewVisit ? (
              <Link to="/visits/$visitId" params={{ visitId: report.visitId }} className="text-primary hover:underline">
                {report.visitNumber}
              </Link>
            ) : (
              report.visitNumber
            )}
          </Detail>
          <Detail term={t('report.details.site')}>{report.lab.siteName}</Detail>
          {report.readyAt === undefined ? null : (
            <Detail term={t('report.details.readyAt')}>{formatDateTime(report.readyAt, clock)}</Detail>
          )}
          {report.authorisedAt === undefined ? null : (
            <Detail term={t('report.details.authorisedAt')}>{formatDateTime(report.authorisedAt, clock)}</Detail>
          )}
        </dl>
      </CardHeader>
      <CardContent className="flex flex-col gap-5">
        {report.interimVersion === undefined ? null : (
          <Alert tone="info">{t('interim.underway', { number: report.interimVersion })}</Alert>
        )}
        {report.restricted ? (
          <div className="flex flex-col gap-3">
            <Alert tone="warning">{t('sensitive.restricted')}</Alert>
            <OpenInEmergency
              recordKind="report"
              recordId={report.id}
              onOpened={() => void queryClient.invalidateQueries({ queryKey: getGetReportQueryKey(report.id) })}
            />
          </div>
        ) : report.sensitive ? (
          <Alert tone="info">{t('sensitive.audited')}</Alert>
        ) : null}
        {report.amendment === undefined ? null : (
          <Alert tone="warning">
            {t('amend.underway', {
              number: report.amendment.replaces,
              reason: report.amendment.reason,
              at: formatDateTime(report.amendment.startedAt, clock),
            })}
          </Alert>
        )}
        {report.amendment !== undefined && canAmend ? <CallOffAmendment report={report} /> : null}
        {report.status === 'authorised' ? (
          <>
            <SignedVersions report={report} />
            <SignatoryComment report={report} editable={false} />
            {canDeliver ? <DeliverySection visitId={report.visitId} /> : null}
            {canAmend ? <AmendReport report={report} /> : null}
            {canAmend ? <VoidReport report={report} /> : null}
          </>
        ) : report.status === 'cancelled' ? (
          // Every test of the visit was cancelled, so there is nothing to sign; what was signed before stays readable.
          <>
            <Alert tone="info">{t('report.cancelled')}</Alert>
            {(report.versions ?? []).length === 0 ? null : <SignedVersions report={report} />}
          </>
        ) : (
          <>
            {(report.versions ?? []).length === 0 ? null : <SignedVersions report={report} />}
            {report.interimVersion !== undefined && canDeliver ? <DeliverySection visitId={report.visitId} /> : null}
            {report.interimVersion !== undefined && canAmend ? <AmendReport report={report} /> : null}
            {canAmend && (report.interimVersion !== undefined || report.amendment !== undefined) ? (
              <VoidReport report={report} />
            ) : null}
            <ReflexNotice visitId={report.visitId} />
            <MissingDetails report={report} />
            {report.coSigning === undefined ? null : (
              <Alert tone="info" className="flex flex-col gap-2">
                <p className="font-medium">{t('coSigning.underway')}</p>
                <CoSigningProgress coSigning={report.coSigning} />
              </Alert>
            )}
            <SignatoryComment report={report} editable={canAuthorise && !report.restricted} />
            <SigningCheck report={report} signing={report.signing} onSigned={onSigned} />
            {canReturnTests && testsReturnable ? <ReturnTests report={report} /> : null}
            {report.restricted ? null : (
              <div className="flex flex-col gap-1">
                <Button asChild variant="secondary" className="w-fit">
                  <a href={getGetReportPreviewUrl(report.id)} target="_blank" rel="noopener noreferrer">
                    {t('report.preview')}
                  </a>
                </Button>
                <p className="text-sm text-muted-foreground">{t('report.previewHint')}</p>
              </div>
            )}
          </>
        )}
        {report.tests.map((test) => (
          <TestSection key={test.orderItemId} test={test} withheld={report.restricted} />
        ))}
      </CardContent>
    </Card>
  );
}

/** Sending the signed report to the patient, for those who may (ADR-050). */
function DeliverySection({ visitId }: { visitId: string }) {
  const { t } = useTranslation('reporting');
  const headingId = useId();
  return (
    <section aria-labelledby={headingId} className="flex flex-col gap-3">
      <h2 id={headingId} className="font-medium">
        {t('delivery.title')}
      </h2>
      <ReportDelivery visitId={visitId} />
    </section>
  );
}

/** The versions signatories signed, the current one first: who signed it and when, its PDF, and its verification page. */
function SignedVersions({ report }: { report: ReportDetails }) {
  const { t } = useTranslation('reporting');
  const headingId = useId();
  const versions = [...(report.versions ?? [])].reverse();
  const seesSensitive = useCan(ReportPermissions.viewSensitive);
  return (
    <section aria-labelledby={headingId} className="flex flex-col gap-3">
      <h2 id={headingId} className="font-medium">
        {t('report.versions.title')}
      </h2>
      {versions.map((version) => (
        <SignedVersionCard
          key={version.id}
          reportId={report.id}
          version={version}
          withheld={report.restricted}
          copies={!report.sensitive || seesSensitive}
        />
      ))}
    </section>
  );
}

/** [withheld]: a sensitive report whose results the staff member may not see, so its PDFs aren't offered (ADR-079). [copies]: whether they may take a letterhead copy, which an emergency never gives (ADR-116). */
function SignedVersionCard({
  reportId,
  version,
  withheld,
  copies,
}: {
  reportId: string;
  version: ReportVersion;
  withheld: boolean;
  copies: boolean;
}) {
  const { t } = useTranslation('reporting');
  const clock = useLabClock();
  const drawsEvidence = useCan(ReportPermissions.drawEvidence);
  return (
    <Alert tone={VERSION_ALERTS[version.status]} className="flex flex-col gap-2">
      <p className="font-medium">
        {t('report.versions.signed', {
          number: version.number,
          signatory: version.signedBy,
          at: formatDateTime(version.signedAt, clock),
        })}{' '}
        <Badge tone={VERSION_BADGES[version.status]}>{t(`report.versions.status.${version.status}`)}</Badge>
      </p>
      {version.amendmentReason === undefined ? null : (
        <p>{t('report.versions.amended', { reason: version.amendmentReason })}</p>
      )}
      {version.interim === true ? <p>{t('report.versions.interim')}</p> : null}
      {version.voidReason === undefined || version.voidedAt === undefined ? null : (
        <p>
          {t('report.versions.voided', { reason: version.voidReason, at: formatDateTime(version.voidedAt, clock) })}
        </p>
      )}
      <div className="flex flex-wrap gap-3">
        {withheld ? null : (
          <Button asChild variant="secondary" className="w-fit">
            <a href={getGetReportVersionPdfUrl(reportId, version.id)} target="_blank" rel="noopener noreferrer">
              {version.status === 'authorised' ? t('report.versions.download') : t('report.versions.original')}
            </a>
          </Button>
        )}
        {version.markedCopy === true && copies ? (
          <Button asChild variant="secondary" className="w-fit">
            <a href={getGetReportVersionMarkedCopyUrl(reportId, version.id)} target="_blank" rel="noopener noreferrer">
              {t('report.versions.marked')}
            </a>
          </Button>
        ) : null}
        {version.letterheadCopy === true && copies ? (
          <Button asChild variant="secondary" className="w-fit">
            <a
              href={getGetReportVersionLetterheadCopyUrl(reportId, version.id)}
              target="_blank"
              rel="noopener noreferrer"
            >
              {t('report.versions.letterhead')}
            </a>
          </Button>
        ) : null}
        {drawsEvidence ? (
          <Button asChild variant="secondary" className="w-fit">
            <Link to="/reports/$reportId/versions/$versionId/evidence" params={{ reportId, versionId: version.id }}>
              {t('report.versions.evidence')}
            </Link>
          </Button>
        ) : null}
        <a
          href={version.verificationUrl}
          target="_blank"
          rel="noopener noreferrer"
          className="self-center text-primary hover:underline"
        >
          {t('report.versions.verify')}
        </a>
      </div>
      <p className="text-sm text-muted-foreground">
        {t('report.versions.hash')} <span className="break-all font-mono">{version.sha256}</span>
      </p>
    </Alert>
  );
}

/** What the site's documents must print and it hasn't given yet, with the way to give it for those who can. */
function MissingDetails({ report }: { report: ReportDetails }) {
  const { t } = useTranslation('reporting');
  const canManageSites = useCan(SitePermissions.manage);
  if (report.missing.length === 0) return null;
  const label = report.lab.registration?.label ?? '';
  return (
    <Alert tone="warning" className="flex flex-col gap-2">
      <p className="font-medium">{t('report.missing.title')}</p>
      <ul className="list-disc pl-5">
        {report.missing.map((detail) => (
          <li key={detail}>
            {detail === 'registration_number'
              ? t('report.missing.registration_number', { label })
              : t('report.missing.site_address')}
          </li>
        ))}
      </ul>
      {canManageSites ? (
        <Link to="/sites/$siteId" params={{ siteId: report.siteId }} className="w-fit text-primary hover:underline">
          {t('report.missing.fix')}
        </Link>
      ) : (
        <p>{t('report.missing.ask')}</p>
      )}
    </Alert>
  );
}

/**
 * Whether you may sign the report today, by the signatory engine (ADR-047), and if not, each block
 * in the way; then whether your signing helper is ready, and at the site where its rules say so
 * (ADR-049), and the Authorise button. Shown only to a signatory at the report's site.
 */
function SigningCheck({
  report,
  signing,
  onSigned,
}: {
  report: ReportDetails;
  signing: ReportSigning | undefined;
  onSigned: () => void;
}) {
  const { t } = useTranslation(['reporting', 'catalog']);
  const headingId = useId();
  const [coSignatories, setCoSignatories] = useState<string[]>([]);
  if (signing === undefined) return null;
  const names = new Map(report.tests.map((test) => [test.testCode, test.name]));
  const describe = (block: SigningBlock) => {
    const test = block.testCode === undefined ? '' : (names.get(block.testCode) ?? block.testCode);
    const department = block.department === undefined ? '' : t(`catalog:tests.departments.${block.department}`);
    return t(`report.signing.blocks.${block.reason}`, { test, department });
  };
  const blocked = (blocks: SigningBlock[]) => (
    <Alert tone="warning" className="flex flex-col gap-2">
      <p className="font-medium">{t('report.signing.blocked')}</p>
      <ul className="list-disc pl-5">
        {blocks.map((block) => (
          <li key={`${block.reason}-${block.testCode ?? ''}`}>{describe(block)}</li>
        ))}
      </ul>
    </Alert>
  );
  if (report.coSigning !== undefined) {
    const outdated = signing.blocks.filter((block) => OUTDATED.has(block.reason));
    return (
      <section aria-labelledby={headingId} className="flex flex-col gap-2">
        <h2 id={headingId} className="font-medium">
          {t('report.signing.title')}
        </h2>
        {!report.coSigning.mine ? null : outdated.length > 0 ? (
          blocked(outdated)
        ) : (
          <>
            <Alert tone="info">{t('coSigning.mine')}</Alert>
            <HelperCheck signing={signing} />
            <Authorise reports={[report.id]} disabled={!readyToSign(signing)} onClosed={onSigned} />
          </>
        )}
        <CancelCoSigning report={report} />
      </section>
    );
  }
  const coSignable = !signing.eligible && signing.coSignatureFor.length > 0;
  return (
    <section aria-labelledby={headingId} className="flex flex-col gap-2">
      <h2 id={headingId} className="font-medium">
        {t('report.signing.title')}
      </h2>
      {signing.eligible ? (
        <>
          <Alert tone="success">{t('report.signing.eligible')}</Alert>
          <HelperCheck signing={signing} />
          <Authorise reports={[report.id]} disabled={!readyToSign(signing)} onClosed={onSigned} />
        </>
      ) : coSignable ? (
        <>
          <Alert tone="info">
            {t('coSigning.needed', {
              departments: signing.coSignatureFor
                .map((department) => t(`catalog:tests.departments.${department}`))
                .join(', '),
            })}
          </Alert>
          <CoSignatoryChooser value={coSignatories} onChange={setCoSignatories} explainNone />
          <HelperCheck signing={signing} />
          <Authorise
            reports={[report.id]}
            coSignatories={coSignatories}
            disabled={!readyToSign(signing) || coSignatories.length === 0}
            onClosed={onSigned}
          />
        </>
      ) : (
        blocked(signing.blocks)
      )}
      {!signing.eligible && signing.interimEligible ? (
        <div className="flex flex-col gap-2">
          <p className="max-w-prose text-sm text-muted-foreground">{t('interim.intro')}</p>
          <HelperCheck signing={signing} />
          <Authorise
            reports={[report.id]}
            interim
            coSignatories={coSignatories}
            disabled={!readyToSign(signing)}
            onClosed={onSigned}
          />
        </div>
      ) : null}
    </section>
  );
}

/** What holds a report back whoever signs it, a co-signatory too: something on it is older than a correction. */
const OUTDATED = new Set<SigningBlock['reason']>(['patient_corrected', 'ranges_corrected', 'comment_outdated']);

/** Whether the signatory's helper can sign now: a certificate registered, a helper connected, and present where the site needs it. */
function readyToSign(signing: ReportSigning): boolean {
  const helper = signing.helper;
  return signing.certificateRegistered && helper !== undefined && (!helper.presenceRequired || helper.presenceShown);
}

/** How the signatory's signing helper stands, and what to do when it can't sign yet. */
function HelperCheck({ signing }: { signing: ReportSigning }) {
  const { t } = useTranslation('reporting');
  const canPair = useCan(ConnectPermissions.pairSigningHelper);
  const helper = signing.helper;
  const pairLink = canPair ? (
    <Link to="/signing-helper" className="w-fit text-primary hover:underline">
      {t('report.signing.helper.open')}
    </Link>
  ) : null;
  if (helper === undefined) {
    return (
      <Alert tone="warning" className="flex flex-col gap-2">
        <p>{t('report.signing.helper.notConnected')}</p>
        {pairLink}
      </Alert>
    );
  }
  if (!signing.certificateRegistered) {
    return <Alert tone="warning">{t('report.signing.helper.noCertificate', { name: helper.name })}</Alert>;
  }
  if (helper.presenceRequired && !helper.presenceShown) {
    return <Alert tone="warning">{t('report.signing.helper.notPresent', { name: helper.name })}</Alert>;
  }
  return (
    <p className="text-sm text-muted-foreground">
      {helper.presenceVia === undefined
        ? t('report.signing.helper.connected', { name: helper.name })
        : t('report.signing.helper.present', { name: helper.name, pc: helper.presenceVia })}
    </p>
  );
}

/** [withheld]: a sensitive report whose results the staff member may not see (ADR-079). */
function TestSection({ test, withheld }: { test: ReportTest; withheld: boolean }) {
  const { t } = useTranslation(['reporting', 'results']);
  const clock = useLabClock();
  const headingId = useId();
  return (
    <section aria-labelledby={headingId} className="flex flex-col gap-2">
      <div className="flex flex-wrap items-center gap-3">
        <h2 id={headingId} className="text-lg font-medium">
          {test.name} <span className="font-mono text-sm text-muted-foreground">{test.testCode}</span>
        </h2>
        <Badge tone={test.validated ? 'success' : 'neutral'}>
          {test.validated ? t('report.validated') : t('report.pending')}
        </Badge>
      </div>
      {!test.validated ? (
        <p className="text-muted-foreground">{t('report.pendingBody')}</p>
      ) : withheld ? (
        <p className="text-muted-foreground">{t('sensitive.withheld')}</p>
      ) : (
        <>
          {test.sampleId === undefined || test.collectedAt === undefined || test.receivedAt === undefined ? null : (
            <p className="text-sm text-muted-foreground">
              {t('report.sample', {
                sample: test.sample,
                sampleId: test.sampleId,
                collected: formatDateTime(test.collectedAt, clock),
                received: formatDateTime(test.receivedAt, clock),
              })}
            </p>
          )}
          {test.method === undefined ? null : (
            <p className="text-sm text-muted-foreground">{t('report.method', { method: test.method })}</p>
          )}
          <Table>
            <TableHead>
              <tr>
                <TableHeader>{t('report.columns.parameter')}</TableHeader>
                <TableHeader>{t('report.columns.result')}</TableHeader>
                <TableHeader>{t('report.columns.flag')}</TableHeader>
                <TableHeader>{t('report.columns.unit')}</TableHeader>
                <TableHeader>{t('report.columns.range')}</TableHeader>
              </tr>
            </TableHead>
            <TableBody>
              {test.values.map((value) => (
                <TableRow key={value.parameterCode}>
                  <TableCell>{value.name}</TableCell>
                  <TableCell className="font-medium tabular-nums">{value.value}</TableCell>
                  <TableCell>
                    {value.flag === undefined || value.flag === 'normal' ? null : (
                      <Badge tone={FLAG_TONES[value.flag]}>{t(`results:flags.${value.flag}`)}</Badge>
                    )}
                  </TableCell>
                  <TableCell>{value.unit ?? ''}</TableCell>
                  <TableCell className="tabular-nums">{formatRange(value.range) ?? ''}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
          {test.comment === undefined ? null : (
            <p className="max-w-prose whitespace-pre-line text-sm">{t('report.comment', { comment: test.comment })}</p>
          )}
        </>
      )}
    </section>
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

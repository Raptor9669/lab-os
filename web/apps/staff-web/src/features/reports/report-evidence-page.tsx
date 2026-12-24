import { type EvidenceEvent, type ReportEvidence, useGetReportEvidence } from '@labos/api-client/reporting';
import { formatDateTime, formatNumber } from '@labos/i18n';
import {
  Alert,
  Button,
  Card,
  CardContent,
  CardHeader,
  CardTitle,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@labos/ui';
import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { reportEvidenceRoute } from '../../app/router';
import { ScreenAccess } from '../../app/screen-access';
import { ReportPermissions } from './permissions';

export function ReportEvidencePage() {
  const { t } = useTranslation('reporting');
  useDocumentTitle(t('evidence.title'));
  return (
    <ScreenAccess permission={ReportPermissions.drawEvidence}>
      <Evidence />
    </ScreenAccess>
  );
}

/**
 * A signed version's data for a §63 certificate, to print (ADR-118). Drawing it is audited, so it is
 * drawn once when the page opens, and never again just because the window came back into view.
 */
function Evidence() {
  const { t } = useTranslation(['reporting', 'common']);
  const { reportId, versionId } = reportEvidenceRoute.useParams();
  const evidence = useGetReportEvidence(reportId, versionId, {
    query: { staleTime: Infinity, refetchOnWindowFocus: false, refetchOnReconnect: false },
  });
  if (evidence.isError) return <ProblemAlert problem={evidence.error} onRetry={() => void evidence.refetch()} />;
  if (evidence.isPending) {
    return (
      <p aria-busy className="text-muted-foreground">
        {t('common:status.loading')}
      </p>
    );
  }
  const data = evidence.data;
  return (
    <div className="flex max-w-5xl flex-col gap-6">
      <header className="flex flex-col gap-3">
        <h1 className="text-xl font-semibold">{t('evidence.title')}</h1>
        <p className="text-muted-foreground">{t('evidence.intro')}</p>
        <Button
          variant="secondary"
          className="w-fit print:hidden"
          onClick={() => {
            window.print();
          }}
        >
          {t('evidence.print')}
        </Button>
      </header>
      <Alert tone={data.unchanged ? 'success' : 'danger'}>
        {t(data.unchanged ? 'evidence.unchanged' : 'evidence.changed')}
      </Alert>
      <FileFacts data={data} />
      <SignatureFacts data={data} />
      <Events data={data} />
    </div>
  );
}

function Facts({ title, facts }: { title: string; facts: readonly (readonly [string, ReactNode])[] }) {
  return (
    <Card>
      <CardHeader>
        <CardTitle>{title}</CardTitle>
      </CardHeader>
      <CardContent>
        <dl className="grid grid-cols-[max-content_1fr] gap-x-6 gap-y-2 text-sm">
          {facts.map(([name, value]) => (
            <div key={name} className="contents">
              <dt className="text-muted-foreground">{name}</dt>
              <dd className="break-all">{value}</dd>
            </div>
          ))}
        </dl>
      </CardContent>
    </Card>
  );
}

function Hash({ value }: { value: string }) {
  return <span className="font-mono">{value}</span>;
}

function FileFacts({ data }: { data: ReportEvidence }) {
  const { t } = useTranslation('reporting');
  const clock = useLabClock();
  return (
    <Facts
      title={t('evidence.file.title')}
      facts={[
        [t('evidence.file.lab'), `${data.labName}, ${data.siteName}`],
        [t('evidence.file.visit'), data.visitNumber],
        [t('evidence.file.version'), data.versionNumber],
        [t('evidence.file.name'), data.fileName],
        [t('evidence.file.size'), t('evidence.file.bytes', { count: data.sizeBytes })],
        [t('evidence.file.template'), data.template],
        [t('evidence.file.algorithm'), data.algorithm],
        [t('evidence.file.hashAtSigning'), <Hash key="signing" value={data.hashAtSigning} />],
        [t('evidence.file.hashNow'), <Hash key="now" value={data.hashNow} />],
        [
          t('evidence.file.drawn'),
          t('evidence.file.drawnBy', { at: formatDateTime(data.drawnAt, clock), name: data.drawnByName ?? '' }),
        ],
      ]}
    />
  );
}

function SignatureFacts({ data }: { data: ReportEvidence }) {
  const { t } = useTranslation('reporting');
  const clock = useLabClock();
  const { certificate } = data;
  return (
    <Facts
      title={t('evidence.signature.title')}
      facts={[
        [t('evidence.signature.signatory'), data.signatory],
        [t('evidence.signature.signedAt'), formatDateTime(data.signedAt, clock)],
        [t('evidence.signature.subject'), certificate.subject],
        [t('evidence.signature.issuer'), certificate.issuer],
        [t('evidence.signature.serial'), <Hash key="serial" value={certificate.serialNumber} />],
        [
          t('evidence.signature.validity'),
          t('evidence.signature.period', {
            from: formatDateTime(certificate.validFrom, clock),
            until: formatDateTime(certificate.validUntil, clock),
          }),
        ],
        [t('evidence.signature.fingerprint'), <Hash key="fingerprint" value={certificate.fingerprint} />],
      ]}
    />
  );
}

function Events({ data }: { data: ReportEvidence }) {
  const { t } = useTranslation('reporting');
  const clock = useLabClock();
  return (
    <section className="flex flex-col gap-3">
      <h2 className="font-medium">{t('evidence.events.title')}</h2>
      <p className="text-sm text-muted-foreground">{t('evidence.events.intro')}</p>
      <Table>
        <TableHead>
          <tr>
            <TableHeader>{t('evidence.events.at')}</TableHeader>
            <TableHeader>{t('evidence.events.action')}</TableHeader>
            <TableHeader>{t('evidence.events.actor')}</TableHeader>
            <TableHeader>{t('evidence.events.seq')}</TableHeader>
            <TableHeader>{t('evidence.events.hash')}</TableHeader>
          </tr>
        </TableHead>
        <TableBody>
          {data.events.map((event, index) => (
            <TableRow key={event.seq ?? `unsealed-${String(index)}`}>
              <TableCell>{formatDateTime(event.occurredAt, clock)}</TableCell>
              <TableCell className="font-mono text-xs">{event.action}</TableCell>
              <TableCell>{event.actorName ?? t('evidence.events.system')}</TableCell>
              <TableCell>{event.seq === undefined ? '–' : formatNumber(event.seq)}</TableCell>
              <TableCell>
                <EventHash event={event} />
              </TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      {data.anchor === undefined ? (
        <p className="text-sm">{t('evidence.anchor.none')}</p>
      ) : (
        <p className="text-sm">
          {t('evidence.anchor.covered', {
            seq: formatNumber(data.anchor.seq),
            at: formatDateTime(data.anchor.anchoredAt, clock),
          })}{' '}
          <span className="break-all font-mono">{data.anchor.hash}</span>
        </p>
      )}
    </section>
  );
}

function EventHash({ event }: { event: EvidenceEvent }) {
  const { t } = useTranslation('reporting');
  if (event.hash === undefined) return <>{t('evidence.events.unsealed')}</>;
  return (
    <span className="flex flex-col gap-1">
      <span className="break-all font-mono text-xs">{event.hash}</span>
      {event.intact === false ? <strong className="text-sm text-danger">{t('evidence.events.altered')}</strong> : null}
    </span>
  );
}

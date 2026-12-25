import { ApiProblem } from '@labos/api-client';
import { useOutcome } from '@labos/api-client/outcomes';
import {
  getListOutdatedReportsQueryKey,
  type OutdatedReport,
  useKeepReportAsSigned,
  useListOutdatedReports,
} from '@labos/api-client/reporting';
import { formatDateTime } from '@labos/i18n';
import {
  Alert,
  Button,
  Card,
  CardContent,
  CardHeader,
  Field,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
  Textarea,
} from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { Fragment, useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { MoreRows } from '../../app/more-rows';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { REPORTS_FEATURE, ReportPermissions } from './permissions';

/** As long as a reason may be (contract: KeptAsSigned). */
const MAX_REASON = 500;

export function OutdatedReportsPage() {
  const { t } = useTranslation('reporting');
  useDocumentTitle(t('outdated.title'));
  return (
    <ScreenAccess feature={REPORTS_FEATURE} permission={ReportPermissions.amend}>
      <OutdatedReports />
    </ScreenAccess>
  );
}

/**
 * The signed reports a corrected patient record or an undone merge left saying something else than
 * the lab's records (REQ-REPT-033): each is opened to be amended, or kept as signed with a reason.
 */
function OutdatedReports() {
  const { t } = useTranslation(['reporting', 'common']);
  const clock = useLabClock();
  const queryClient = useQueryClient();
  const list = useListOutdatedReports();
  const [keeping, setKeeping] = useState<string>();
  const [message, setMessage] = useOutcome();
  const refresh = () => void queryClient.invalidateQueries({ queryKey: getListOutdatedReportsQueryKey() });

  return (
    <Card>
      <CardHeader className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('outdated.title')}</h1>
        <p className="max-w-3xl text-muted-foreground">{t('outdated.intro')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {message === undefined ? null : <Alert tone="success">{message}</Alert>}
        <MoreRows more={list.data?.more} />
        {list.isError ? (
          <ProblemAlert problem={list.error} onRetry={() => void list.refetch()} />
        ) : list.isPending ? (
          <p aria-busy className="text-muted-foreground">
            {t('common:status.loading')}
          </p>
        ) : list.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('outdated.empty')}</p>
        ) : (
          <Table>
            <TableHead>
              <tr>
                <TableHeader>{t('outdated.columns.patient')}</TableHeader>
                <TableHeader>{t('outdated.columns.visit')}</TableHeader>
                <TableHeader>{t('outdated.columns.version')}</TableHeader>
                <TableHeader>{t('outdated.columns.reasons')}</TableHeader>
                <TableHeader>
                  <span className="sr-only">{t('outdated.columns.actions')}</span>
                </TableHeader>
              </tr>
            </TableHead>
            <TableBody>
              {list.data.items.map((item) => (
                <Fragment key={item.versionId}>
                  <TableRow>
                    <TableCell>
                      {item.patientName}{' '}
                      <span className="font-mono text-sm text-muted-foreground">{item.patientNumber}</span>
                    </TableCell>
                    <TableCell className="font-mono">{item.visitNumber}</TableCell>
                    <TableCell className="tabular-nums">
                      {t('outdated.signed', { number: item.versionNumber, date: formatDateTime(item.signedAt, clock) })}
                    </TableCell>
                    <TableCell>
                      <ul className="flex flex-col gap-1">
                        {item.reasons.map((reason) => (
                          <li key={reason}>{t(`outdated.reasons.${reason}`)}</li>
                        ))}
                      </ul>
                    </TableCell>
                    <TableCell>
                      <div className="flex justify-end gap-2">
                        <Button asChild size="sm">
                          <Link
                            to="/reports/$reportId"
                            params={{ reportId: item.reportId }}
                            aria-label={t('outdated.openFor', { number: item.visitNumber })}
                          >
                            {t('outdated.open')}
                          </Link>
                        </Button>
                        <Button
                          size="sm"
                          variant="secondary"
                          aria-label={t('outdated.keepFor', { number: item.visitNumber })}
                          onClick={() => {
                            setMessage(undefined);
                            setKeeping(item.versionId);
                          }}
                        >
                          {t('outdated.keep')}
                        </Button>
                      </div>
                    </TableCell>
                  </TableRow>
                  {keeping === item.versionId ? (
                    <TableRow>
                      <TableCell colSpan={5}>
                        <KeepForm
                          report={item}
                          onCancel={() => {
                            setKeeping(undefined);
                          }}
                          onStale={refresh}
                          onKept={() => {
                            setKeeping(undefined);
                            setMessage(t('outdated.kept', { number: item.visitNumber }));
                            refresh();
                          }}
                        />
                      </TableCell>
                    </TableRow>
                  ) : null}
                </Fragment>
              ))}
            </TableBody>
          </Table>
        )}
      </CardContent>
    </Card>
  );
}

interface KeepFormProps {
  report: OutdatedReport;
  onCancel: () => void;
  /** The records changed again, or someone else decided first, so the list should be read again. */
  onStale: () => void;
  onKept: () => void;
}

function KeepForm({ report, onCancel, onStale, onKept }: KeepFormProps) {
  const { t } = useTranslation('reporting');
  const id = useId();
  const input = useRef<HTMLTextAreaElement>(null);
  const [reason, setReason] = useState('');
  const [missing, setMissing] = useState(false);
  const keep = useKeepReportAsSigned({
    mutation: {
      onSuccess: onKept,
      onError: (error) => {
        if (error instanceof ApiProblem && error.status === 412) onStale();
      },
    },
  });

  useEffect(() => {
    input.current?.focus();
  }, []);

  return (
    <form
      noValidate
      aria-labelledby={`${id}-title`}
      className="flex flex-col gap-3 py-2"
      onSubmit={(event) => {
        event.preventDefault();
        const trimmed = reason.trim();
        setMissing(trimmed === '');
        if (trimmed === '') {
          input.current?.focus();
          return;
        }
        keep.mutate({
          versionId: report.versionId,
          data: { reason: trimmed },
          headers: { 'If-Match': `"${String(report.version)}"` },
        });
      }}
    >
      <h2 id={`${id}-title`} className="font-medium">
        {t('outdated.form.title', { number: report.visitNumber })}
      </h2>
      {keep.error === null ? null : <ProblemAlert problem={keep.error} />}
      <Field
        id={`${id}-reason`}
        label={t('outdated.form.reason')}
        hint={t('outdated.form.reasonHint')}
        error={missing ? t('outdated.form.required') : undefined}
        required
      >
        {(control) => (
          <Textarea
            {...control}
            ref={input}
            value={reason}
            maxLength={MAX_REASON}
            onChange={(event) => {
              setReason(event.target.value);
            }}
          />
        )}
      </Field>
      <div className="flex gap-3">
        <Button type="submit" disabled={keep.isPending}>
          {keep.isPending ? t('outdated.form.saving') : t('outdated.form.submit')}
        </Button>
        <Button type="button" variant="ghost" onClick={onCancel}>
          {t('outdated.form.cancel')}
        </Button>
      </div>
    </form>
  );
}

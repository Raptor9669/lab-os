import {
  type RetentionScheduleEntry,
  type RetentionStanding,
  useGetRetentionStanding,
  useListLegalHolds,
} from '@labos/api-client/platform';
import { formatDateTime } from '@labos/i18n';
import {
  Alert,
  Badge,
  Card,
  CardContent,
  CardHeader,
  Field,
  Select,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@labos/ui';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { HoldForm } from './hold-form';
import { HoldList } from './hold-list';
import { RetentionPermissions } from './permissions';

export function LegalHoldsPage() {
  const { t } = useTranslation('platform');
  useDocumentTitle(t('legalHolds.title'));
  return (
    <ScreenAccess permission={RetentionPermissions.manage}>
      <LegalHolds />
    </ScreenAccess>
  );
}

/** How long records are kept, what is past its period, and the legal holds that keep records longer (ADR-115). */
function LegalHolds() {
  const { t } = useTranslation(['platform', 'common']);
  const standing = useGetRetentionStanding();
  const holds = useListLegalHolds();
  const text = useScheduleText();
  const [scheduleKey, setScheduleKey] = useState('');
  if (standing.isError) return <ProblemAlert problem={standing.error} onRetry={() => void standing.refetch()} />;
  if (standing.isPending) {
    return (
      <p aria-busy className="text-muted-foreground">
        {t('common:status.loading')}
      </p>
    );
  }
  const { schedule } = standing.data;
  const recordName = (key: string) => {
    const entry = schedule.find((candidate) => candidate.key === key);
    return entry === undefined ? key : text(entry.record);
  };
  return (
    <div className="flex max-w-5xl flex-col gap-6">
      <Card>
        <CardHeader className="flex flex-col gap-2">
          <h1 className="text-xl font-semibold">{t('legalHolds.title')}</h1>
          <p className="text-muted-foreground">{t('legalHolds.intro')}</p>
        </CardHeader>
        <CardContent>
          {holds.isError ? (
            <ProblemAlert problem={holds.error} onRetry={() => void holds.refetch()} />
          ) : holds.isPending ? (
            <p aria-busy className="text-muted-foreground">
              {t('common:status.loading')}
            </p>
          ) : holds.data.items.length === 0 ? (
            <p className="text-muted-foreground">{t('legalHolds.empty')}</p>
          ) : (
            <HoldList holds={holds.data.items} recordName={recordName} />
          )}
        </CardContent>
      </Card>
      <Card>
        <CardHeader className="flex flex-col gap-2">
          <h2 className="text-lg font-semibold">{t('legalHolds.place.title')}</h2>
          <p className="text-muted-foreground">{t('legalHolds.place.body')}</p>
        </CardHeader>
        <CardContent>
          <HoldForm
            on={scheduleKey === '' ? undefined : { scheduleKey }}
            onPlaced={() => {
              setScheduleKey('');
            }}
          >
            <Field id="hold-records" label={t('legalHolds.place.records')} required>
              {(control) => (
                <Select
                  {...control}
                  value={scheduleKey}
                  onChange={(event) => {
                    setScheduleKey(event.target.value);
                  }}
                >
                  <option value="">{t('legalHolds.place.choose')}</option>
                  {schedule.map((entry) => (
                    <option key={entry.key} value={entry.key}>
                      {text(entry.record)}
                    </option>
                  ))}
                </Select>
              )}
            </Field>
          </HoldForm>
        </CardContent>
      </Card>
      <Schedule standing={standing.data} />
    </div>
  );
}

function Schedule({ standing }: { standing: RetentionStanding }) {
  const { t } = useTranslation('platform');
  const clock = useLabClock();
  const text = useScheduleText();
  const run = standing.latestRun;
  const count = (entry: RetentionScheduleEntry, field: 'pastPeriod' | 'held' | 'deleted') => {
    const kinds = run?.kinds.filter((kind) => kind.scheduleKey === entry.key) ?? [];
    return kinds.length === 0 ? '–' : kinds.reduce((sum, kind) => sum + kind[field], 0);
  };
  return (
    <Card>
      <CardHeader className="flex flex-col gap-2">
        <h2 className="text-lg font-semibold">{t('retention.title')}</h2>
        <p className="text-muted-foreground">
          {run === undefined ? t('retention.noRun') : t('retention.run', { at: formatDateTime(run.finishedAt, clock) })}
        </p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        <Alert tone="info">{t(standing.deleting ? 'retention.deleting' : 'retention.notDeleting')}</Alert>
        <Table>
          <TableHead>
            <tr>
              <TableHeader>{t('retention.columns.record')}</TableHeader>
              <TableHeader>{t('retention.columns.period')}</TableHeader>
              <TableHeader>{t('retention.columns.pastPeriod')}</TableHeader>
              <TableHeader>{t('retention.columns.held')}</TableHeader>
              <TableHeader>{t('retention.columns.deleted')}</TableHeader>
            </tr>
          </TableHead>
          <TableBody>
            {standing.schedule.map((entry) => (
              <TableRow key={entry.key}>
                <TableCell>{text(entry.record)}</TableCell>
                <TableCell>
                  {text(entry.period)}{' '}
                  {entry.confirmed ? null : <Badge tone="warning">{t('retention.unconfirmed')}</Badge>}
                </TableCell>
                <TableCell>{count(entry, 'pastPeriod')}</TableCell>
                <TableCell>{count(entry, 'held')}</TableCell>
                <TableCell>{count(entry, 'deleted')}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </CardContent>
    </Card>
  );
}

/** A schedule text in the reader's language; English always has one. */
function useScheduleText() {
  const { i18n } = useTranslation();
  return (texts: Record<string, string>) => texts[i18n.language] ?? texts['en'] ?? '';
}

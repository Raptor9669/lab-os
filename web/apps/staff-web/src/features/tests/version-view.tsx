import type { DeltaRule, Parameter, ReferenceRange, TestVersion, TestVersionStatus } from '@labos/api-client/catalog';
import { formatDateTime } from '@labos/i18n';
import { Badge, Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@labos/ui';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { fromDays } from './version-form';

const STATUS_TONES = { draft: 'info', rejected: 'danger', approved: 'success' } as const;

export function StatusBadge({ status }: { status: TestVersionStatus }) {
  const { t } = useTranslation('catalog');
  return <Badge tone={STATUS_TONES[status]}>{t(`tests.status.${status}`)}</Badge>;
}

/** A version of a test as it reads: what it is, its parameters and their ranges, and its review. */
export function VersionView({ version }: { version: TestVersion }) {
  const { t } = useTranslation('catalog');
  const clock = useLabClock();
  const { routine, urgent } = version.turnaroundHours;
  const turnaround = [
    t('tests.version.routineHours', { count: routine }),
    ...(urgent === undefined ? [] : [t('tests.version.urgentHours', { count: urgent })]),
  ].join(', ');
  return (
    <div className="flex flex-col gap-4">
      <dl className="grid grid-cols-[max-content_1fr] gap-x-6 gap-y-2 text-sm">
        <dt className="text-muted-foreground">{t('tests.version.name')}</dt>
        <dd>{version.name}</dd>
        <dt className="text-muted-foreground">{t('tests.version.department')}</dt>
        <dd>
          {version.department === undefined
            ? t('tests.version.noDepartment')
            : t(`tests.departments.${version.department}`)}
        </dd>
        {version.method === undefined ? null : (
          <>
            <dt className="text-muted-foreground">{t('tests.version.method')}</dt>
            <dd>{version.method}</dd>
          </>
        )}
        <dt className="text-muted-foreground">{t('tests.version.tube')}</dt>
        <dd>{t(`tests.tubes.${version.tube}`)}</dd>
        <dt className="text-muted-foreground">{t('tests.version.turnaround')}</dt>
        <dd>{turnaround}</dd>
        {version.preparation === undefined ? null : (
          <>
            <dt className="text-muted-foreground">{t('tests.version.preparation')}</dt>
            <dd className="whitespace-pre-line">{version.preparation}</dd>
          </>
        )}
        <dt className="text-muted-foreground">{t('tests.version.sensitive')}</dt>
        <dd>{version.sensitive ? t('tests.version.sensitiveYes') : t('tests.version.sensitiveNo')}</dd>
      </dl>
      <Table aria-label={t('tests.version.parameters')}>
        <TableHead>
          <tr>
            <TableHeader>{t('tests.version.parameter')}</TableHeader>
            <TableHeader>{t('tests.version.baseTest')}</TableHeader>
            <TableHeader>{t('tests.version.decimals')}</TableHeader>
            <TableHeader>{t('tests.version.ranges')}</TableHeader>
          </tr>
        </TableHead>
        <TableBody>
          {version.parameters.map((parameter) => (
            <ParameterRow key={parameter.code} parameter={parameter} />
          ))}
        </TableBody>
      </Table>
      <Review version={version} clock={clock} />
    </div>
  );
}

function ParameterRow({ parameter }: { parameter: Parameter }) {
  const { t } = useTranslation('catalog');
  const rangeText = useRangeText();
  const criticalText = useCriticalText();
  const deltaText = useDeltaText();
  const unit = parameter.baseTest.unit;
  return (
    <TableRow>
      <TableCell>
        <span className="font-medium">{parameter.name}</span>
        <span className="ml-2 text-sm text-muted-foreground">{parameter.code}</span>
      </TableCell>
      <TableCell>
        <span>{parameter.baseTest.name}</span>
        <span className="block text-xs text-muted-foreground">
          {t('baseTest.details', { loinc: parameter.baseTest.loinc, specimen: parameter.baseTest.specimen })}
        </span>
      </TableCell>
      <TableCell>{unit === undefined ? t('tests.version.noUnit') : parameter.decimals}</TableCell>
      <TableCell>
        {parameter.answers !== undefined && parameter.answers.length > 0 ? (
          <ul className="flex flex-col gap-1" aria-label={t('tests.version.answers')}>
            {parameter.answers.map((answer) => (
              <li key={answer.label}>
                {answer.abnormal ? t('tests.version.abnormalAnswer', { label: answer.label }) : answer.label}
              </li>
            ))}
          </ul>
        ) : parameter.narrative === true ? (
          <span>{t('tests.version.narrative')}</span>
        ) : parameter.ranges.length === 0 ? (
          <span className="text-muted-foreground">{t('tests.version.noRanges')}</span>
        ) : (
          <ul className="flex flex-col gap-1">
            {parameter.ranges.map((range) => (
              <li key={`${range.sex}-${String(range.ageFromDays)}`}>
                {rangeText(range, parameter.decimals ?? 0, unit ?? '')}
                {range.criticalLow === undefined && range.criticalHigh === undefined ? null : (
                  <span className="block text-sm font-medium text-danger">
                    {criticalText(range, parameter.decimals ?? 0, unit ?? '')}
                  </span>
                )}
                <span className="block text-xs text-muted-foreground">
                  {t('tests.version.source', { source: range.source })}
                </span>
              </li>
            ))}
          </ul>
        )}
        {parameter.calculation === undefined ? null : (
          <p className="mt-2 text-sm">
            <span className="font-mono">
              {t('tests.version.calculated', { formula: parameter.calculation.formula })}
            </span>
            <span className="block text-xs text-muted-foreground">
              {t('tests.version.source', { source: parameter.calculation.source })}
            </span>
          </p>
        )}
        {parameter.delta === undefined ? null : (
          <p className="mt-2 text-sm">
            {deltaText(parameter.delta, parameter.decimals ?? 0, unit ?? '')}
            <span className="block text-xs text-muted-foreground">
              {t('tests.version.source', { source: parameter.delta.source })}
            </span>
          </p>
        )}
      </TableCell>
    </TableRow>
  );
}

function Review({ version, clock }: { version: TestVersion; clock: ReturnType<typeof useLabClock> }) {
  const { t } = useTranslation('catalog');
  if (version.status === 'approved' && version.approvedAt !== undefined) {
    return (
      <div className="flex flex-col gap-1 text-sm text-muted-foreground">
        <p>
          {t('tests.version.approvedBy', {
            name: version.approvedBy ?? '',
            date: formatDateTime(version.approvedAt, clock),
          })}
        </p>
        {version.reviewNote === undefined ? null : <p>{t('tests.version.note', { note: version.reviewNote })}</p>}
      </div>
    );
  }
  if (version.status === 'rejected' && version.rejectedAt !== undefined) {
    return (
      <div className="flex flex-col gap-1 text-sm">
        <p className="text-muted-foreground">
          {t('tests.version.rejectedBy', {
            name: version.rejectedBy ?? '',
            date: formatDateTime(version.rejectedAt, clock),
          })}
        </p>
        <p className="font-medium text-danger">{t('tests.version.reason', { reason: version.reviewNote ?? '' })}</p>
      </div>
    );
  }
  return (
    <p className="text-sm text-muted-foreground">
      {t('tests.version.updatedAt', { date: formatDateTime(version.updatedAt, clock) })}
    </p>
  );
}

/** A range as it reads, such as "Female, 18 years and over: 12.0 – 15.5 g/dL". */
function useRangeText(): (range: ReferenceRange, decimals: number, unit: string) => string {
  const { t } = useTranslation('catalog');
  const age = (days: number) => {
    const { value, unit } = fromDays(days);
    return t(`tests.age.${unit}`, { count: value });
  };
  const ageBand = (from: number, to: number | undefined) => {
    if (to === undefined) return from === 0 ? t('tests.age.all') : t('tests.age.from', { from: age(from) });
    if (from === 0) return t('tests.age.below', { to: age(to) });
    return t('tests.age.band', { from: age(from), to: age(to) });
  };
  // Limits show to the decimals the parameter is reported to; the server allows no more.
  const limits = (range: ReferenceRange, decimals: number, unit: string) => {
    const low = range.low?.toFixed(decimals);
    const high = range.high?.toFixed(decimals);
    if (low !== undefined && high !== undefined) return t('tests.limits.between', { low, high, unit });
    if (low !== undefined) return t('tests.limits.from', { low, unit });
    return t('tests.limits.upTo', { high: high ?? '', unit });
  };
  return (range, decimals, unit) =>
    t('tests.version.range', {
      sex: t(`tests.sexes.${range.sex}`),
      age: ageBand(range.ageFromDays, range.ageToDays),
      limits: limits(range, decimals, unit),
    });
}

/** A delta rule (ADR-070): the largest change in the unit, as a percent, or either, within some days. */
function useDeltaText(): (delta: DeltaRule, decimals: number, unit: string) => string {
  const { t } = useTranslation('catalog');
  return (delta, decimals, unit) => {
    const change = delta.maxChange?.toFixed(decimals);
    const days = delta.withinDays;
    if (change !== undefined && delta.maxPercent !== undefined) {
      return t('tests.version.deltaBoth', { change, unit, percent: delta.maxPercent, count: days });
    }
    if (change !== undefined) return t('tests.version.deltaChange', { change, unit, count: days });
    return t('tests.version.deltaPercent', { percent: delta.maxPercent ?? 0, count: days });
  };
}

/** A range's critical limits (ADR-068), to the parameter's decimals: below 7.0 or above 20.0, or one of them. */
function useCriticalText(): (range: ReferenceRange, decimals: number, unit: string) => string {
  const { t } = useTranslation('catalog');
  return (range, decimals, unit) => {
    const low = range.criticalLow?.toFixed(decimals);
    const high = range.criticalHigh?.toFixed(decimals);
    if (low !== undefined && high !== undefined) return t('tests.version.criticalBoth', { low, high, unit });
    if (low !== undefined) return t('tests.version.criticalBelow', { low, unit });
    return t('tests.version.criticalAbove', { high: high ?? '', unit });
  };
}

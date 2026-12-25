import type { LeveyJennings, LeveyJenningsPoint } from '@labos/api-client/quality';
import { formatDate, formatDateTime, formatUnit } from '@labos/i18n';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@labos/ui';
import { useTranslation } from 'react-i18next';
import { CartesianGrid, Line, LineChart, ReferenceLine, Tooltip, XAxis, YAxis } from 'recharts';
import { useLabClock } from '../../app/clock';
import { formatRules, formatSds, useQcNames } from './qc-format';

/** The chart's lines at whole SDs: the mean, then the warning and rejection limits either side. */
const LIMITS = [
  { at: 0, stroke: 'var(--color-muted-foreground)', dash: undefined },
  { at: 1, stroke: 'var(--color-border)', dash: '2 4' },
  { at: 2, stroke: 'var(--color-warning)', dash: '6 4' },
  { at: 3, stroke: 'var(--color-danger)', dash: undefined },
] as const;
/** Never less than ±4 SD, so the rejection limit always shows with room beyond it. */
const MIN_REACH = 4;

interface Plotted extends LeveyJenningsPoint {
  index: number;
  failed: boolean;
}

/**
 * The Levey-Jennings chart (REQ-QUAL-006): each value of one control material, in the order it was
 * run, as SDs from the target's mean at the time, so a change of target keeps the chart readable.
 * One series, so no legend; the table beneath lists the same values, for screen readers and print.
 */
export function LeveyJenningsChart({ chart }: { chart: LeveyJennings }) {
  const { t } = useTranslation('quality');
  const clock = useLabClock();
  const names = useQcNames();
  const caption = t('qc.chart.caption', {
    parameter: names.parameter(chart),
    test: names.test(chart.test),
    analyzer: chart.analyzer.name,
    material: names.material(chart.material),
    from: formatDate(chart.from),
    to: formatDate(chart.to),
  });
  if (chart.points.length === 0) return <p className="text-muted-foreground">{t('qc.chart.empty')}</p>;

  const points: Plotted[] = chart.points.map((point, index) => ({ ...point, index, failed: point.rules.length > 0 }));
  const reach = Math.max(MIN_REACH, Math.ceil(Math.max(...points.map((point) => Math.abs(point.z)))));
  const unit = formatUnit(chart.unit ?? '');

  return (
    <figure className="flex flex-col gap-4">
      <figcaption className="text-sm text-muted-foreground">{caption}</figcaption>
      <div role="img" aria-label={caption}>
        <LineChart responsive data={points} style={{ width: '100%', height: 300 }} margin={{ top: 8, right: 16 }}>
          <CartesianGrid vertical={false} stroke="var(--color-border)" strokeOpacity={0.5} />
          <XAxis
            dataKey="index"
            type="number"
            domain={[0, Math.max(points.length - 1, 1)]}
            allowDecimals={false}
            tickFormatter={(index: number) => {
              const point = points[index];
              return point === undefined ? '' : formatDate(point.runAt.slice(0, 10));
            }}
            stroke="var(--color-muted-foreground)"
            tick={{ fontSize: 12 }}
          />
          <YAxis
            domain={[-reach, reach]}
            ticks={Array.from({ length: reach * 2 + 1 }, (_, step) => step - reach)}
            tickFormatter={(z: number) => formatSds(z).replace('.00', '')}
            label={{
              value: t('qc.chart.axis'),
              angle: -90,
              position: 'insideLeft',
              offset: 12,
              fontSize: 12,
              // Centred on the axis; it would start there otherwise, and run off the chart.
              style: { textAnchor: 'middle' },
            }}
            stroke="var(--color-muted-foreground)"
            tick={{ fontSize: 12 }}
            width={64}
          />
          {LIMITS.flatMap((limit) =>
            (limit.at === 0 ? [0] : [limit.at, -limit.at]).map((at) => (
              <ReferenceLine key={at} y={at} stroke={limit.stroke} strokeDasharray={limit.dash} />
            )),
          )}
          <Tooltip
            content={({ active, payload }) => {
              const point = active ? (payload[0]?.payload as Plotted | undefined) : undefined;
              if (point === undefined) return null;
              return (
                <div className="rounded-md border border-border bg-surface px-3 py-2 text-sm shadow-sm">
                  <p className="font-medium">{formatDateTime(point.runAt, clock)}</p>
                  <p className="tabular-nums">
                    {point.value} {unit} ({formatSds(point.z)} SD)
                  </p>
                  {point.failed ? <p>{formatRules(point.rules)}</p> : null}
                </div>
              );
            }}
          />
          <Line
            type="linear"
            dataKey="z"
            stroke="var(--color-primary)"
            strokeWidth={2}
            isAnimationActive={false}
            dot={({ cx, cy, payload, index }: { cx?: number; cy?: number; payload?: Plotted; index?: number }) => (
              <circle
                key={index}
                cx={cx}
                cy={cy}
                r={payload?.failed === true ? 6 : 4}
                fill={payload?.failed === true ? 'var(--color-danger)' : 'var(--color-primary)'}
                stroke="var(--color-surface)"
                strokeWidth={2}
              />
            )}
            activeDot={{ r: 7 }}
          />
        </LineChart>
      </div>
      <details>
        <summary className="cursor-pointer text-sm">{t('qc.chart.values')}</summary>
        <Table aria-label={t('qc.chart.values')}>
          <TableHead>
            <TableRow>
              <TableHeader>{t('qc.columns.runAt')}</TableHeader>
              <TableHeader>{t('qc.columns.value')}</TableHeader>
              <TableHeader>{t('qc.columns.target')}</TableHeader>
              <TableHeader>{t('qc.columns.sds')}</TableHeader>
              <TableHeader>{t('qc.columns.rules')}</TableHeader>
            </TableRow>
          </TableHead>
          <TableBody>
            {points.map((point) => (
              <TableRow key={point.runId}>
                <TableCell>{formatDateTime(point.runAt, clock)}</TableCell>
                <TableCell className="tabular-nums">
                  {point.value} {unit}
                </TableCell>
                <TableCell className="tabular-nums">{t('target', { mean: point.mean, sd: point.sd, unit })}</TableCell>
                <TableCell className="tabular-nums">{formatSds(point.z)}</TableCell>
                <TableCell>{formatRules(point.rules)}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </details>
    </figure>
  );
}

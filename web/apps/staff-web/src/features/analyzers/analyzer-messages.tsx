import { type InstrumentResult, type ResultOutcome, useListAnalyzerMessages } from '@labos/api-client/instruments';
import { formatDateTime } from '@labos/i18n';
import {
  Alert,
  Badge,
  type BadgeProps,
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
import { useId } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { ProblemAlert } from '../../app/problem-alert';

/** How often the list asks again, so what the analyzer sends shows while someone watches it. */
const REFRESH_MS = 15_000;

export const OUTCOME_TONES: Record<ResultOutcome, NonNullable<BadgeProps['tone']>> = {
  received: 'success',
  held: 'info',
  unmatched: 'warning',
  unmapped: 'warning',
  'not-ordered': 'warning',
  ambiguous: 'warning',
  'quality-control': 'neutral',
  dismissed: 'neutral',
};

/**
 * What the analyzer sent, newest first (ADR-043): each message's results and what became of each,
 * with its frames as received, for the interface validation and for tracing a result.
 */
export function AnalyzerMessages({ analyzerId }: { analyzerId: string }) {
  const { t } = useTranslation(['instruments', 'common']);
  const titleId = useId();
  const clock = useLabClock();
  const messages = useListAnalyzerMessages(analyzerId, { query: { refetchInterval: REFRESH_MS } });

  return (
    <Card aria-labelledby={titleId} className="max-w-5xl">
      <CardHeader className="flex flex-col gap-1">
        <h2 id={titleId} className="text-lg font-semibold">
          {t('messages.title')}
        </h2>
        <p className="text-muted-foreground">{t('messages.intro')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {messages.isError ? (
          <ProblemAlert problem={messages.error} onRetry={() => void messages.refetch()} />
        ) : messages.isPending ? (
          <p aria-busy className="text-muted-foreground">
            {t('common:status.loading')}
          </p>
        ) : messages.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('messages.empty')}</p>
        ) : (
          messages.data.items.map((message) => (
            <section
              key={message.id}
              aria-label={t('messages.label', { at: formatDateTime(message.receivedAt, clock) })}
              className="flex flex-col gap-2 rounded-md border border-border p-3"
            >
              <p className="text-sm text-muted-foreground">
                {[
                  t('messages.received', { at: formatDateTime(message.receivedAt, clock) }),
                  t('messages.queries', { count: message.queries.length }),
                  t('messages.results', { count: message.results.length }),
                ].join(' · ')}
              </p>
              {message.problem === undefined ? null : (
                <Alert tone="warning">{t('messages.problem', { problem: message.problem })}</Alert>
              )}
              {message.results.length === 0 ? null : <ResultTable results={message.results} />}
              <details>
                <summary className="cursor-pointer text-sm">{t('messages.frames')}</summary>
                <pre className="mt-2 overflow-x-auto rounded bg-muted p-2 text-xs">{message.frames}</pre>
              </details>
            </section>
          ))
        )}
      </CardContent>
    </Card>
  );
}

function ResultTable({ results }: { results: InstrumentResult[] }) {
  const { t } = useTranslation('instruments');
  return (
    <Table>
      <TableHead>
        <tr>
          <TableHeader>{t('results.columns.sampleId')}</TableHeader>
          <TableHeader>{t('results.columns.code')}</TableHeader>
          <TableHeader>{t('results.columns.value')}</TableHeader>
          <TableHeader>{t('results.columns.flags')}</TableHeader>
          <TableHeader>{t('results.columns.outcome')}</TableHeader>
        </tr>
      </TableHead>
      <TableBody>
        {results.map((result) => (
          <TableRow key={result.id}>
            <TableCell className="font-mono">{result.sampleId}</TableCell>
            <TableCell className="font-mono">{result.code}</TableCell>
            <TableCell className="tabular-nums">{`${result.value} ${result.units}`.trim()}</TableCell>
            <TableCell className="font-mono">{result.flags}</TableCell>
            <TableCell>
              <Badge tone={OUTCOME_TONES[result.outcome]}>{t(`results.outcomes.${result.outcome}`)}</Badge>
            </TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  );
}

import { useOutcome } from '@labos/api-client/outcomes';
import { getListWaitingWasteBagsQueryKey, useListWaitingWasteBags, type WasteBag } from '@labos/api-client/statutory';
import { formatDateTime } from '@labos/i18n';
import {
  Alert,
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
import { Fragment, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { MoreRows } from '../../app/more-rows';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useRememberedState } from '../../app/screen-memory';
import { useCan } from '../../app/session';
import { SiteSelect } from '../analytics/site-select';
import { HandoverForm } from './handover-form';
import { WastePermissions } from './permissions';
import { RecordBagForm } from './record-bag-form';
import { StrikeOutForm } from './strike-out-form';
import { kilogramsOf } from './weight';

/**
 * The bench's side of the biomedical-waste register (ADR-109): each bag recorded as it is closed,
 * and the bags waiting, handed to the treatment facility together (REQ-STAT-001, REQ-STAT-002).
 */
export function WasteBagsPage() {
  const { t } = useTranslation('statutory');
  useDocumentTitle(t('bags.title'));
  const [siteId, setSiteId] = useRememberedState('statutory.waste.site', '');
  return (
    <ScreenAccess permission={WastePermissions.record}>
      <div className="flex max-w-5xl flex-col gap-6">
        <header className="flex flex-col gap-2">
          <h1 className="text-xl font-semibold">{t('bags.title')}</h1>
          <p className="max-w-prose text-muted-foreground">{t('bags.intro')}</p>
        </header>
        <SiteSelect siteId={siteId} onChange={setSiteId} />
        {siteId === '' ? null : <SiteBags key={siteId} siteId={siteId} />}
      </div>
    </ScreenAccess>
  );
}

function SiteBags({ siteId }: { siteId: string }) {
  const { t } = useTranslation(['statutory', 'common']);
  const queryClient = useQueryClient();
  const waiting = useListWaitingWasteBags({ siteId });
  const [message, setMessage] = useOutcome();
  const refresh = () => void queryClient.invalidateQueries({ queryKey: getListWaitingWasteBagsQueryKey({ siteId }) });
  const done = (text: string) => {
    setMessage(text);
    refresh();
  };

  return (
    <>
      <RecordBagForm
        siteId={siteId}
        onRecorded={(barcode) => {
          done(t('bags.form.recorded', { barcode }));
        }}
      />
      {message === undefined ? null : <Alert tone="success">{message}</Alert>}
      <Card aria-label={t('bags.waiting')}>
        <CardHeader>
          <h2 className="text-lg font-semibold">{t('bags.waiting')}</h2>
        </CardHeader>
        <CardContent className="flex flex-col gap-4">
          <MoreRows more={waiting.data?.more} />
          {waiting.isError ? (
            <ProblemAlert problem={waiting.error} onRetry={() => void waiting.refetch()} />
          ) : waiting.isPending ? (
            <p className="text-muted-foreground">{t('common:status.loading')}</p>
          ) : waiting.data.items.length === 0 ? (
            <p className="text-muted-foreground">{t('bags.none')}</p>
          ) : (
            <WaitingBags siteId={siteId} bags={waiting.data.items} onDone={done} onStale={refresh} />
          )}
        </CardContent>
      </Card>
    </>
  );
}

interface WaitingBagsProps {
  siteId: string;
  bags: WasteBag[];
  onDone: (message: string) => void;
  onStale: () => void;
}

function WaitingBags({ siteId, bags, onDone, onStale }: WaitingBagsProps) {
  const { t } = useTranslation('statutory');
  const clock = useLabClock();
  const canCorrect = useCan(WastePermissions.correct);
  const [picked, setPicked] = useState<ReadonlySet<string>>(new Set());
  const [striking, setStriking] = useState<string>();
  // A bag that left meanwhile is no longer chosen.
  const chosen = bags.filter((bag) => picked.has(bag.id));
  const choose = (ids: string[], on: boolean) => {
    setPicked((before) => {
      const after = new Set(before);
      for (const id of ids) {
        if (on) after.add(id);
        else after.delete(id);
      }
      return after;
    });
  };

  return (
    <>
      <Table>
        <TableHead>
          <tr>
            <TableHeader>
              <input
                type="checkbox"
                className="size-5 shrink-0 accent-primary"
                aria-label={t('bags.chooseAll')}
                checked={chosen.length === bags.length}
                onChange={(event) => {
                  choose(
                    bags.map((bag) => bag.id),
                    event.target.checked,
                  );
                }}
              />
            </TableHeader>
            <TableHeader>{t('bags.columns.barcode')}</TableHeader>
            <TableHeader>{t('bags.columns.category')}</TableHeader>
            <TableHeader className="text-right">{t('bags.columns.weight')}</TableHeader>
            <TableHeader>{t('bags.columns.pretreatment')}</TableHeader>
            <TableHeader>{t('bags.columns.closed')}</TableHeader>
            {canCorrect ? (
              <TableHeader>
                <span className="sr-only">{t('bags.columns.actions')}</span>
              </TableHeader>
            ) : null}
          </tr>
        </TableHead>
        <TableBody>
          {bags.map((bag) => (
            <Fragment key={bag.id}>
              <TableRow>
                <TableCell>
                  <input
                    type="checkbox"
                    className="size-5 shrink-0 accent-primary"
                    aria-label={t('bags.chooseBag', { barcode: bag.barcode })}
                    checked={picked.has(bag.id)}
                    onChange={(event) => {
                      choose([bag.id], event.target.checked);
                    }}
                  />
                </TableCell>
                <TableCell className="font-mono">{bag.barcode}</TableCell>
                <TableCell>{t(`categories.${bag.category}`)}</TableCell>
                <TableCell className="text-right tabular-nums">
                  {t('weight', { kg: kilogramsOf(bag.weightGrams) })}
                </TableCell>
                <TableCell>{t(`pretreatments.${bag.pretreatment}`)}</TableCell>
                <TableCell className="tabular-nums">{formatDateTime(bag.closedAt, clock)}</TableCell>
                {canCorrect ? (
                  <TableCell className="text-right">
                    <Button
                      size="sm"
                      variant="ghost"
                      aria-label={t('strikeOut.for', { barcode: bag.barcode })}
                      onClick={() => {
                        setStriking(bag.id);
                      }}
                    >
                      {t('strikeOut.action')}
                    </Button>
                  </TableCell>
                ) : null}
              </TableRow>
              {striking === bag.id ? (
                <TableRow>
                  <TableCell colSpan={7}>
                    <StrikeOutForm
                      bag={bag}
                      onCancel={() => {
                        setStriking(undefined);
                      }}
                      onStale={onStale}
                      onDone={() => {
                        setStriking(undefined);
                        onDone(t('strikeOut.done', { barcode: bag.barcode }));
                      }}
                    />
                  </TableCell>
                </TableRow>
              ) : null}
            </Fragment>
          ))}
        </TableBody>
      </Table>
      <HandoverForm
        siteId={siteId}
        bags={chosen}
        onStale={onStale}
        onDone={(facility) => {
          onDone(t('handover.done', { count: chosen.length, facility }));
        }}
      />
    </>
  );
}

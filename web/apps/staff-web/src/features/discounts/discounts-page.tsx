import { ApiProblem } from '@labos/api-client';
import {
  type Discount,
  getListPendingDiscountsQueryKey,
  useApproveDiscount,
  useListPendingDiscounts,
  useRefuseDiscount,
} from '@labos/api-client/billing';
import { useOutcome } from '@labos/api-client/outcomes';
import { formatDateTime, formatRupees } from '@labos/i18n';
import {
  Alert,
  Badge,
  Button,
  Card,
  CardContent,
  CardHeader,
  Field,
  Input,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { Fragment, useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { BILLS_FEATURE } from '../bills/permissions';
import { MAX_NOTE } from './discount-terms';
import { DiscountPermissions } from './permissions';
import { DiscountAmount } from './visit-discount';

export function DiscountsPage() {
  const { t } = useTranslation('billing');
  useDocumentTitle(t('approvals.title'));
  return (
    <ScreenAccess feature={BILLS_FEATURE} permission={DiscountPermissions.approve}>
      <PendingDiscounts />
    </ScreenAccess>
  );
}

/** The discounts waiting at the approver's sites, oldest first, to approve within their limit or refuse (ADR-053). */
function PendingDiscounts() {
  const { t } = useTranslation(['billing', 'common']);
  const clock = useLabClock();
  const queryClient = useQueryClient();
  const pending = useListPendingDiscounts();
  const [refusing, setRefusing] = useState<string>();
  const [message, setMessage] = useOutcome();
  const refresh = () => void queryClient.invalidateQueries({ queryKey: getListPendingDiscountsQueryKey() });
  const approve = useApproveDiscount({
    mutation: {
      onSuccess: (discount) => {
        setMessage(t('approvals.approved', { visit: discount.visit.number }));
        refresh();
      },
      onError: (error) => {
        if (error instanceof ApiProblem && error.status === 412) refresh();
      },
    },
  });

  return (
    <Card className="max-w-5xl">
      <CardHeader className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('approvals.title')}</h1>
        <p className="text-muted-foreground">{t('approvals.intro')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {message === undefined ? null : <Alert tone="success">{message}</Alert>}
        {approve.error === null ? null : <ProblemAlert problem={approve.error} />}
        {pending.isError ? (
          <ProblemAlert problem={pending.error} onRetry={() => void pending.refetch()} />
        ) : pending.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : pending.data.items.length === 0 ? (
          <p className="text-muted-foreground">{t('approvals.none')}</p>
        ) : (
          <Table>
            <TableHead>
              <tr>
                <TableHeader>{t('approvals.columns.visit')}</TableHeader>
                <TableHeader>{t('approvals.columns.asked')}</TableHeader>
                <TableHeader className="text-right">{t('approvals.columns.total')}</TableHeader>
                <TableHeader className="text-right">{t('approvals.columns.discount')}</TableHeader>
                <TableHeader>{t('approvals.columns.reason')}</TableHeader>
                <TableHeader>
                  <span className="sr-only">{t('approvals.columns.actions')}</span>
                </TableHeader>
              </tr>
            </TableHead>
            <TableBody>
              {pending.data.items.map((discount) => (
                <Fragment key={discount.id}>
                  <TableRow>
                    <TableCell>
                      <Link
                        to="/visits/$visitId"
                        params={{ visitId: discount.visit.id }}
                        className="font-mono text-primary underline-offset-4 hover:underline"
                      >
                        {discount.visit.number}
                      </Link>
                    </TableCell>
                    <TableCell>
                      <span className="flex flex-col">
                        <span>{formatDateTime(discount.requestedAt, clock)}</span>{' '}
                        <span className="text-sm text-muted-foreground">{discount.requestedBy}</span>
                      </span>
                    </TableCell>
                    <TableCell className="text-right tabular-nums">{formatRupees(discount.subtotalPaise)}</TableCell>
                    <TableCell className="text-right">
                      <DiscountAmount discount={discount} />
                    </TableCell>
                    <TableCell>{discount.reason}</TableCell>
                    <TableCell>
                      <span className="flex flex-wrap justify-end gap-2">
                        {discount.approvable ? (
                          <Button
                            size="sm"
                            disabled={approve.isPending}
                            aria-label={t('approvals.approveVisit', { visit: discount.visit.number })}
                            onClick={() => {
                              setMessage(undefined);
                              approve.mutate({
                                discountId: discount.id,
                                headers: { 'If-Match': `"${String(discount.version)}"` },
                              });
                            }}
                          >
                            {t('approvals.approve')}
                          </Button>
                        ) : (
                          <Badge tone="neutral">{t('approvals.notYours')}</Badge>
                        )}
                        <Button
                          size="sm"
                          variant="ghost"
                          aria-label={t('approvals.refuseVisit', { visit: discount.visit.number })}
                          onClick={() => {
                            setMessage(undefined);
                            setRefusing(discount.id);
                          }}
                        >
                          {t('approvals.refuse')}
                        </Button>
                      </span>
                    </TableCell>
                  </TableRow>
                  {refusing === discount.id ? (
                    <TableRow>
                      <TableCell colSpan={6}>
                        <RefusalForm
                          discount={discount}
                          onCancel={() => {
                            setRefusing(undefined);
                          }}
                          onRefused={() => {
                            setRefusing(undefined);
                            setMessage(t('approvals.refused', { visit: discount.visit.number }));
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

interface RefusalFormProps {
  discount: Discount;
  onCancel: () => void;
  onRefused: () => void;
}

function RefusalForm({ discount, onCancel, onRefused }: RefusalFormProps) {
  const { t } = useTranslation('billing');
  const id = useId();
  const input = useRef<HTMLInputElement>(null);
  const [note, setNote] = useState('');
  const [problem, setProblem] = useState(false);
  const refuse = useRefuseDiscount({ mutation: { onSuccess: onRefused } });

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
        const trimmed = note.trim();
        if (trimmed === '') {
          setProblem(true);
          input.current?.focus();
          return;
        }
        setProblem(false);
        refuse.mutate({
          discountId: discount.id,
          data: { note: trimmed },
          headers: { 'If-Match': `"${String(discount.version)}"` },
        });
      }}
    >
      <h2 id={`${id}-title`} className="font-medium">
        {t('approvals.refusal.title', { visit: discount.visit.number })}
      </h2>
      {refuse.error === null ? null : <ProblemAlert problem={refuse.error} />}
      <Field
        id={`${id}-note`}
        label={t('approvals.refusal.note')}
        hint={t('approvals.refusal.noteHint')}
        error={problem ? t('approvals.refusal.noteRequired') : undefined}
        required
      >
        {(control) => (
          <Input
            {...control}
            ref={input}
            value={note}
            maxLength={MAX_NOTE}
            autoComplete="off"
            onChange={(event) => {
              setNote(event.target.value);
            }}
          />
        )}
      </Field>
      <div className="flex gap-3">
        <Button type="submit" disabled={refuse.isPending}>
          {refuse.isPending ? t('approvals.refusal.refusing') : t('approvals.refusal.submit')}
        </Button>
        <Button type="button" variant="ghost" onClick={onCancel}>
          {t('approvals.refusal.cancel')}
        </Button>
      </div>
    </form>
  );
}

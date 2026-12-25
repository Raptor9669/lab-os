import { useOutcome } from '@labos/api-client/outcomes';
import {
  type DiscountRule,
  type DiscountRuleList,
  getListDiscountRulesQueryKey,
  useListDiscountRules,
  useSetDiscountRule,
} from '@labos/api-client/pricing';
import { formatDateTime } from '@labos/i18n';
import {
  Alert,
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
import { Fragment, useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { useDocumentTitle } from '../../app/hooks';
import { ProblemAlert } from '../../app/problem-alert';
import { ScreenAccess } from '../../app/screen-access';
import { useCan } from '../../app/session';
import { RATES_FEATURE, RatePermissions } from '../rates/permissions';

const PERCENT = /^\d{1,3}$/;

export function DiscountLimitsPage() {
  const { t } = useTranslation('pricing');
  useDocumentTitle(t('limits.title'));
  return (
    <ScreenAccess feature={RATES_FEATURE} permission={RatePermissions.view}>
      <DiscountLimits />
    </ScreenAccess>
  );
}

/** The most each billing role may discount a visit without approval, which the lab admin sets (ADR-053). */
function DiscountLimits() {
  const { t } = useTranslation(['pricing', 'platform', 'common']);
  const clock = useLabClock();
  const canManage = useCan(RatePermissions.manage);
  const rules = useListDiscountRules();
  const [editing, setEditing] = useState<string>();
  const [saved, setSaved] = useOutcome();

  return (
    <Card className="max-w-4xl">
      <CardHeader className="flex flex-col gap-2">
        <h1 className="text-xl font-semibold">{t('limits.title')}</h1>
        <p className="text-muted-foreground">{t('limits.intro')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {saved === undefined ? null : <Alert tone="success">{saved}</Alert>}
        {rules.isError ? (
          <ProblemAlert problem={rules.error} onRetry={() => void rules.refetch()} />
        ) : rules.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : (
          <Table>
            <TableHead>
              <tr>
                <TableHeader>{t('limits.columns.role')}</TableHeader>
                <TableHeader className="text-right">{t('limits.columns.limit')}</TableHeader>
                <TableHeader>{t('limits.columns.set')}</TableHeader>
                {canManage ? (
                  <TableHeader>
                    <span className="sr-only">{t('limits.columns.actions')}</span>
                  </TableHeader>
                ) : null}
              </tr>
            </TableHead>
            <TableBody>
              {rules.data.items.map((rule) => {
                const role = t(`platform:roles.${rule.role}.name`);
                return (
                  <Fragment key={rule.role}>
                    <TableRow>
                      <TableCell>{role}</TableCell>
                      <TableCell className="text-right tabular-nums">{`${String(rule.limitPercent)}%`}</TableCell>
                      <TableCell className="text-muted-foreground">
                        {rule.setAt === undefined
                          ? t('limits.default')
                          : t('limits.setBy', { time: formatDateTime(rule.setAt, clock), name: rule.setBy ?? '' })}
                      </TableCell>
                      {canManage ? (
                        <TableCell className="text-right">
                          <Button
                            variant="ghost"
                            size="sm"
                            aria-label={t('limits.change', { role })}
                            onClick={() => {
                              setSaved(undefined);
                              setEditing(rule.role);
                            }}
                          >
                            {t('limits.edit')}
                          </Button>
                        </TableCell>
                      ) : null}
                    </TableRow>
                    {editing === rule.role ? (
                      <TableRow>
                        <TableCell colSpan={4}>
                          <LimitForm
                            rule={rule}
                            role={role}
                            onCancel={() => {
                              setEditing(undefined);
                            }}
                            onSaved={(message) => {
                              setEditing(undefined);
                              setSaved(message);
                            }}
                          />
                        </TableCell>
                      </TableRow>
                    ) : null}
                  </Fragment>
                );
              })}
            </TableBody>
          </Table>
        )}
      </CardContent>
    </Card>
  );
}

interface LimitFormProps {
  rule: DiscountRule;
  /** The role's name, as staff read it. */
  role: string;
  onCancel: () => void;
  onSaved: (message: string) => void;
}

function LimitForm({ rule, role, onCancel, onSaved }: LimitFormProps) {
  const { t } = useTranslation('pricing');
  const id = useId();
  const input = useRef<HTMLInputElement>(null);
  const queryClient = useQueryClient();
  const [limit, setLimit] = useState(String(rule.limitPercent));
  const [problem, setProblem] = useState(false);
  const save = useSetDiscountRule({
    mutation: {
      onSuccess: (updated) => {
        queryClient.setQueryData<DiscountRuleList>(getListDiscountRulesQueryKey(), (list) =>
          list === undefined
            ? list
            : { items: list.items.map((each) => (each.role === updated.role ? updated : each)) },
        );
        onSaved(t('limits.saved', { role, limit: updated.limitPercent }));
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
        const typed = limit.trim();
        const percent = Number(typed);
        if (!PERCENT.test(typed) || percent > 100) {
          setProblem(true);
          input.current?.focus();
          return;
        }
        setProblem(false);
        save.mutate({ role: rule.role, data: { limitPercent: percent } });
      }}
    >
      <h2 id={`${id}-title`} className="font-medium">
        {t('limits.form.title', { role })}
      </h2>
      {save.error === null ? null : <ProblemAlert problem={save.error} />}
      <Field
        id={`${id}-limit`}
        label={t('limits.form.limit')}
        hint={t('limits.form.limitHint')}
        error={problem ? t('limits.form.limitInvalid') : undefined}
        required
      >
        {(control) => (
          <Input
            {...control}
            ref={input}
            value={limit}
            inputMode="numeric"
            maxLength={3}
            autoComplete="off"
            className="max-w-24 tabular-nums"
            onChange={(event) => {
              setLimit(event.target.value);
            }}
          />
        )}
      </Field>
      <div className="flex gap-3">
        <Button type="submit" disabled={save.isPending}>
          {save.isPending ? t('limits.form.saving') : t('limits.form.submit')}
        </Button>
        <Button type="button" variant="ghost" onClick={onCancel}>
          {t('limits.form.cancel')}
        </Button>
      </div>
    </form>
  );
}

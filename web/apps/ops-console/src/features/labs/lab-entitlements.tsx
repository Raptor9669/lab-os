import { useOutcome } from '@labos/api-client/outcomes';
import {
  getGetLabEntitlementsQueryKey,
  type LabEntitlements as Entitlements,
  type LabOverride,
  type NewLabOverride,
  useEndLabOverride,
  useGetLabEntitlements,
  useGrantLabOverride,
} from '@labos/api-client/saas';
import { newIdempotencyKey } from '@labos/api-client';
import { formatDate, formatDateTime, parseDate, todayInIst } from '@labos/i18n';
import { Alert, Button, Card, CardContent, CardHeader, CardTitle, Field, Input, Select, Textarea } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';
import { useCan } from '../../app/session';
import { LabPermissions } from './permissions';

const MAX_REASON = 500;
const WHOLE_NUMBER = /^\d{1,9}$/;

/** What a lab has beyond its plan (REQ-SAAS-013, ADR-146): paid add-ons and agreed limits, each with its reason. */
export function LabEntitlements({ labId }: { labId: string }) {
  const { t } = useTranslation(['ops', 'common']);
  const headingId = useId();
  const queryClient = useQueryClient();
  const canChange = useCan(LabPermissions.changePlan);
  const entitlements = useGetLabEntitlements(labId);
  const [done, setDone] = useOutcome();
  const settled = (now: Entitlements, message: string) => {
    queryClient.setQueryData(getGetLabEntitlementsQueryKey(labId), now);
    setDone(message);
  };
  const end = useEndLabOverride({
    mutation: {
      onSuccess: (now) => {
        settled(now, t('lab.entitlements.ended'));
      },
    },
  });
  const nameOf = (key: string) => {
    const known = [...(entitlements.data?.features ?? []), ...(entitlements.data?.limits ?? [])];
    return known.find((each) => each.key === key)?.description ?? key;
  };
  const standing = (override: LabOverride) =>
    override.included === undefined
      ? override.limit === undefined
        ? t('lab.entitlements.noLimit')
        : t('lab.entitlements.limitOf', { count: override.limit })
      : t(override.included ? 'lab.entitlements.included' : 'lab.entitlements.leftOut');
  return (
    <Card aria-labelledby={headingId}>
      <CardHeader>
        <CardTitle id={headingId}>{t('lab.entitlements.title')}</CardTitle>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {done === undefined ? null : <Alert tone="success">{done}</Alert>}
        {entitlements.isError ? (
          <ProblemAlert problem={entitlements.error} onRetry={() => void entitlements.refetch()} />
        ) : entitlements.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : (
          <>
            {entitlements.data.overrides.length === 0 ? (
              <p className="text-sm">{t('lab.entitlements.none')}</p>
            ) : (
              <ul className="flex flex-col gap-3">
                {entitlements.data.overrides.map((override) => (
                  <li key={override.id} className="flex flex-wrap items-start justify-between gap-3">
                    <span>
                      <span className="font-medium">{nameOf(override.entitlement)}</span>: {standing(override)}{' '}
                      <span className="block text-sm text-muted-foreground">
                        {override.until === undefined
                          ? t('lab.entitlements.since', { from: formatDateTime(override.from, '24h') })
                          : t('lab.entitlements.between', {
                              from: formatDateTime(override.from, '24h'),
                              until: formatDateTime(override.until, '24h'),
                            })}{' '}
                        {override.reason}
                      </span>
                    </span>
                    {canChange ? (
                      <Button
                        size="sm"
                        variant="secondary"
                        disabled={end.isPending}
                        aria-label={t('lab.entitlements.endLabel', { name: nameOf(override.entitlement) })}
                        onClick={() => {
                          setDone(undefined);
                          end.mutate({ labId, overrideId: override.id });
                        }}
                      >
                        {t('lab.entitlements.end')}
                      </Button>
                    ) : null}
                  </li>
                ))}
              </ul>
            )}
            {end.error === null || done !== undefined ? null : <ProblemAlert problem={end.error} />}
            {canChange ? (
              <GrantForm
                labId={labId}
                entitlements={entitlements.data}
                onGranted={(now) => {
                  settled(now, t('lab.entitlements.granted'));
                }}
              />
            ) : null}
          </>
        )}
      </CardContent>
    </Card>
  );
}

interface GrantFormProps {
  labId: string;
  entitlements: Entitlements;
  onGranted: (now: Entitlements) => void;
}

type GrantProblem = 'choice' | 'limit' | 'reason' | 'until';

/** Gives the lab an add-on it lacks, or another limit, for a reason. Compliance features aren't offered: every LIS plan has them. */
function GrantForm({ labId, entitlements, onGranted }: GrantFormProps) {
  const { t } = useTranslation('ops');
  const id = useId();
  const [key, setKey] = useState('');
  const [limit, setLimit] = useState('');
  const [reason, setReason] = useState('');
  const [until, setUntil] = useState('');
  const [problems, setProblems] = useState<ReadonlySet<GrantProblem>>(new Set());
  const [attempt, setAttempt] = useState({ body: '', key: '' });
  const grant = useGrantLabOverride({
    mutation: {
      onSuccess: (now) => {
        setKey('');
        setLimit('');
        setReason('');
        setUntil('');
        onGranted(now);
      },
    },
  });
  const addOns = entitlements.features.filter((feature) => !feature.included && !feature.compliance);
  const isLimit = entitlements.limits.some((each) => each.key === key);
  const submit = () => {
    const typedLimit = limit.trim();
    const typedUntil = until.trim();
    const lastDay = typedUntil === '' ? undefined : parseDate(typedUntil);
    const found = new Set<GrantProblem>();
    if (key === '') found.add('choice');
    if (isLimit && typedLimit !== '' && !WHOLE_NUMBER.test(typedLimit)) found.add('limit');
    if (reason.trim() === '') found.add('reason');
    if (typedUntil !== '' && (lastDay === undefined || lastDay < todayInIst())) found.add('until');
    setProblems(found);
    if (found.size > 0) return;
    const data: NewLabOverride = {
      entitlement: key,
      ...(isLimit ? (typedLimit === '' ? {} : { limit: Number(typedLimit) }) : { included: true }),
      reason: reason.trim(),
      // Through the end of the day named, in India.
      ...(lastDay === undefined ? {} : { until: `${lastDay}T23:59:59+05:30` }),
    };
    const body = JSON.stringify(data);
    const current = attempt.body === body ? attempt : { body, key: newIdempotencyKey() };
    setAttempt(current);
    grant.mutate({ labId, data, headers: { 'Idempotency-Key': current.key } });
  };
  const show = (problem: GrantProblem, message: string) => (problems.has(problem) ? message : undefined);
  return (
    <form
      noValidate
      aria-label={t('lab.entitlements.grantTitle')}
      className="flex flex-col gap-3"
      onSubmit={(event) => {
        event.preventDefault();
        submit();
      }}
    >
      <Field
        id={`${id}-what`}
        label={t('lab.entitlements.what')}
        error={show('choice', t('lab.entitlements.problems.choice'))}
        required
      >
        {(control) => (
          <Select
            {...control}
            value={key}
            onChange={(event) => {
              setKey(event.target.value);
            }}
          >
            <option value="">{t('lab.entitlements.choose')}</option>
            {addOns.length === 0 ? null : (
              <optgroup label={t('lab.entitlements.addOns')}>
                {addOns.map((feature) => (
                  <option key={feature.key} value={feature.key}>
                    {feature.description}
                  </option>
                ))}
              </optgroup>
            )}
            <optgroup label={t('lab.entitlements.limits')}>
              {entitlements.limits.map((each) => (
                <option key={each.key} value={each.key}>
                  {each.value === undefined
                    ? t('lab.entitlements.unlimitedChoice', { name: each.description })
                    : t('lab.entitlements.limitChoice', { name: each.description, value: each.value })}
                </option>
              ))}
            </optgroup>
          </Select>
        )}
      </Field>
      {isLimit ? (
        <Field
          id={`${id}-limit`}
          label={t('lab.entitlements.limit')}
          hint={t('lab.entitlements.limitHint')}
          error={show('limit', t('lab.entitlements.problems.limit'))}
          className="max-w-48"
        >
          {(control) => (
            <Input
              {...control}
              value={limit}
              inputMode="numeric"
              maxLength={9}
              autoComplete="off"
              onChange={(event) => {
                setLimit(event.target.value);
              }}
            />
          )}
        </Field>
      ) : null}
      <Field
        id={`${id}-reason`}
        label={t('lab.entitlements.reason')}
        hint={t('lab.entitlements.reasonHint')}
        error={show('reason', t('lab.entitlements.problems.reason'))}
        required
      >
        {(control) => (
          <Textarea
            {...control}
            rows={2}
            maxLength={MAX_REASON}
            value={reason}
            onChange={(event) => {
              setReason(event.target.value);
            }}
          />
        )}
      </Field>
      <Field
        id={`${id}-until`}
        label={t('lab.entitlements.until')}
        hint={t('lab.entitlements.untilHint', { today: formatDate(todayInIst()) })}
        error={show('until', t('lab.entitlements.problems.until'))}
        className="max-w-48"
      >
        {(control) => (
          <Input
            {...control}
            value={until}
            inputMode="numeric"
            placeholder="DD-MM-YYYY"
            maxLength={10}
            autoComplete="off"
            onChange={(event) => {
              setUntil(event.target.value);
            }}
          />
        )}
      </Field>
      {grant.error === null ? null : <ProblemAlert problem={grant.error} />}
      <Button type="submit" variant="secondary" className="w-fit" disabled={grant.isPending}>
        {grant.isPending ? t('lab.entitlements.granting') : t('lab.entitlements.grant')}
      </Button>
    </form>
  );
}

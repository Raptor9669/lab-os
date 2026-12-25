import {
  getGetQcRequirementQueryKey,
  type QcRequirement,
  useGetQcRequirement,
  useSetQcRequirement,
  WhenQcMissing,
} from '@labos/api-client/quality';
import { useOutcome } from '@labos/api-client/outcomes';
import { Alert, Button, Card, CardContent, CardHeader, ChoiceGroup, Field, Input } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ProblemAlert } from '../../app/problem-alert';

/** How long a QC run may count for a result, in hours (server: QcRequirement). */
const MIN_HOURS = 1;
const MAX_HOURS = 168;
const CHOICES = Object.values(WhenQcMissing);

/** What happens to results measured without a QC run that passed in time (REQ-QUAL-017, ADR-145). */
export function QcRequirementCard() {
  const { t } = useTranslation(['quality', 'common']);
  const requirement = useGetQcRequirement();
  return (
    <Card>
      <CardHeader className="flex flex-col gap-2">
        <h2 className="text-lg font-semibold">{t('setup.requirement.title')}</h2>
        <p className="max-w-prose text-muted-foreground">{t('setup.requirement.intro')}</p>
      </CardHeader>
      <CardContent>
        {requirement.isError ? (
          <ProblemAlert problem={requirement.error} onRetry={() => void requirement.refetch()} />
        ) : requirement.isPending ? (
          <p aria-busy className="text-muted-foreground">
            {t('common:status.loading')}
          </p>
        ) : (
          <RequirementForm requirement={requirement.data} />
        )}
      </CardContent>
    </Card>
  );
}

function RequirementForm({ requirement }: { requirement: QcRequirement }) {
  const { t } = useTranslation('quality');
  const id = useId();
  const queryClient = useQueryClient();
  const [whenMissing, setWhenMissing] = useState(requirement.whenMissing);
  const [hours, setHours] = useState(String(requirement.withinHours));
  const [invalid, setInvalid] = useState(false);
  const [done, setDone] = useOutcome();
  const set = useSetQcRequirement({
    mutation: {
      onSuccess: (saved) => {
        queryClient.setQueryData(getGetQcRequirementQueryKey(), saved);
        setDone(t('setup.requirement.saved'));
      },
    },
  });
  return (
    <form
      noValidate
      aria-label={t('setup.requirement.title')}
      className="flex flex-col gap-4"
      onSubmit={(event) => {
        event.preventDefault();
        const withinHours = Number(hours.trim());
        const valid = Number.isInteger(withinHours) && withinHours >= MIN_HOURS && withinHours <= MAX_HOURS;
        setInvalid(!valid);
        if (valid) set.mutate({ data: { whenMissing, withinHours } });
      }}
    >
      {done === undefined ? null : <Alert tone="success">{done}</Alert>}
      {set.error === null ? null : <ProblemAlert problem={set.error} />}
      <ChoiceGroup<WhenQcMissing>
        name={`${id}-when-missing`}
        legend={t('setup.requirement.whenMissing')}
        choices={CHOICES.map((each) => ({ value: each, label: t(`setup.requirement.choices.${each}`) }))}
        value={whenMissing}
        onChange={(chosen) => {
          setWhenMissing(chosen);
          setDone(undefined);
        }}
      />
      <Field
        id={`${id}-hours`}
        label={t('setup.requirement.withinHours')}
        hint={t('setup.requirement.withinHoursHint')}
        error={invalid ? t('setup.requirement.withinHoursRange') : undefined}
        required
      >
        {(control) => (
          <Input
            {...control}
            value={hours}
            inputMode="numeric"
            autoComplete="off"
            className="max-w-32 tabular-nums"
            onChange={(event) => {
              setHours(event.target.value);
              setDone(undefined);
            }}
          />
        )}
      </Field>
      <Button type="submit" className="w-fit" disabled={set.isPending}>
        {set.isPending ? t('setup.requirement.saving') : t('setup.requirement.save')}
      </Button>
    </form>
  );
}

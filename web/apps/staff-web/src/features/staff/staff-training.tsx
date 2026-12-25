import { newIdempotencyKey } from '@labos/api-client';
import {
  getGetStaffTrainingQueryKey,
  getListStaffRegistrationsQueryKey,
  type StaffMember,
  type Training,
  useGetStaffTraining,
  useRecordStaffTraining,
  useStrikeOutStaffTraining,
} from '@labos/api-client/platform';
import { formatDate, formatDateTime, todayInIst } from '@labos/i18n';
import { Badge, Button, Card, CardContent, CardHeader, CardTitle, Field, Input, Textarea } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { type SyntheticEvent, useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLabClock } from '../../app/clock';
import { ProblemAlert } from '../../app/problem-alert';
import { hours } from './training-hours';

/** As the server allows. */
const MAX_NAME = 200;
const MAX_REASON = 500;
const MIN_HOURS = 0.25;
const MAX_HOURS = 100;

/** The training a technologist did, and how much counts towards this year's hours (ADR-117). */
export function StaffTrainingCard({ member, canManage }: { member: StaffMember; canManage: boolean }) {
  const { t } = useTranslation(['platform', 'common']);
  const headingId = useId();
  const training = useGetStaffTraining(member.id);
  return (
    <Card aria-labelledby={headingId}>
      <CardHeader className="flex flex-col gap-2">
        <CardTitle id={headingId}>{t('training.title')}</CardTitle>
        <p className="text-sm text-muted-foreground">{t('training.intro')}</p>
      </CardHeader>
      <CardContent className="flex flex-col gap-6">
        {training.isError ? (
          <ProblemAlert problem={training.error} onRetry={() => void training.refetch()} />
        ) : training.isPending ? (
          <p aria-busy className="text-muted-foreground">
            {t('common:status.loading')}
          </p>
        ) : (
          <>
            <p className="font-medium">
              {t('training.year', {
                done: hours(training.data.minutesInYear),
                needed: hours(training.data.minutesNeeded),
              })}
            </p>
            {training.data.items.length === 0 ? (
              <p className="text-muted-foreground">{t('training.empty')}</p>
            ) : (
              <ul className="flex flex-col divide-y divide-border">
                {training.data.items.map((item) => (
                  <TrainingItem key={item.id} userId={member.id} item={item} canManage={canManage} />
                ))}
              </ul>
            )}
          </>
        )}
        {canManage ? <TrainingForm userId={member.id} /> : null}
      </CardContent>
    </Card>
  );
}

/** Loads the training and the registrations again, after either changed. */
function useReloadTraining(userId: string) {
  const queryClient = useQueryClient();
  return () => {
    void queryClient.invalidateQueries({ queryKey: getGetStaffTrainingQueryKey(userId) });
    void queryClient.invalidateQueries({ queryKey: getListStaffRegistrationsQueryKey() });
  };
}

function TrainingItem({ userId, item, canManage }: { userId: string; item: Training; canManage: boolean }) {
  const { t } = useTranslation('platform');
  const clock = useLabClock();
  const struckOut = item.struckOutAt !== undefined;
  return (
    <li className="flex flex-col gap-1 py-3 first:pt-0 last:pb-0">
      <p className="flex flex-wrap items-center gap-2 font-medium">
        <span className={struckOut ? 'line-through' : undefined}>{item.title}</span>
        {struckOut ? <Badge tone="neutral">{t('training.struckOut')}</Badge> : null}
      </p>
      <p className="text-sm">
        {t('training.item', {
          provider: item.provider,
          date: formatDate(item.completedOn),
          hours: hours(item.minutes),
        })}
      </p>
      {item.struckOutAt === undefined ? (
        canManage ? (
          <StrikeOut userId={userId} item={item} />
        ) : null
      ) : (
        <p className="text-sm text-muted-foreground">
          {t('training.struckOutBy', {
            name: item.struckOutByName ?? '',
            at: formatDateTime(item.struckOutAt, clock),
            reason: item.struckOutReason ?? '',
          })}
        </p>
      )}
    </li>
  );
}

function StrikeOut({ userId, item }: { userId: string; item: Training }) {
  const { t } = useTranslation(['platform', 'common']);
  const reload = useReloadTraining(userId);
  const [open, setOpen] = useState(false);
  const [reason, setReason] = useState('');
  const strikeOut = useStrikeOutStaffTraining({ mutation: { onSuccess: reload } });
  if (!open) {
    return (
      <Button
        variant="ghost"
        size="sm"
        className="w-fit"
        aria-label={t('training.strikeOut.named', { title: item.title })}
        onClick={() => {
          setOpen(true);
        }}
      >
        {t('training.strikeOut.start')}
      </Button>
    );
  }
  const submit = (event: SyntheticEvent) => {
    event.preventDefault();
    strikeOut.mutate({ userId, trainingId: item.id, data: { reason: reason.trim() } });
  };
  return (
    <form className="flex max-w-xl flex-col gap-3" onSubmit={submit}>
      <Field id={`strike-${item.id}`} label={t('training.strikeOut.reason')} required>
        {(control) => (
          <Textarea
            {...control}
            value={reason}
            maxLength={MAX_REASON}
            onChange={(event) => {
              setReason(event.target.value);
            }}
          />
        )}
      </Field>
      {strikeOut.error === null ? null : <ProblemAlert problem={strikeOut.error} />}
      <div className="flex gap-2">
        <Button type="submit" variant="primary" size="sm" disabled={reason.trim() === '' || strikeOut.isPending}>
          {t('training.strikeOut.submit')}
        </Button>
        <Button
          variant="ghost"
          size="sm"
          onClick={() => {
            setOpen(false);
          }}
        >
          {t('common:actions.cancel')}
        </Button>
      </div>
    </form>
  );
}

const EMPTY = { title: '', provider: '', completedOn: '', hours: '' };

function TrainingForm({ userId }: { userId: string }) {
  const { t } = useTranslation('platform');
  const id = useId();
  const reload = useReloadTraining(userId);
  const [form, setForm] = useState(EMPTY);
  const [idempotencyKey, setIdempotencyKey] = useState(newIdempotencyKey);
  const record = useRecordStaffTraining({
    mutation: {
      onSuccess: () => {
        setForm(EMPTY);
        setChecked(false);
        setIdempotencyKey(newIdempotencyKey());
        reload();
      },
    },
  });
  const [checked, setChecked] = useState(false);
  const spent = Number(form.hours);
  const problems: Partial<Record<keyof typeof EMPTY, 'required' | 'future' | 'hours'>> = {
    ...(form.title.trim() === '' ? { title: 'required' } : {}),
    ...(form.provider.trim() === '' ? { provider: 'required' } : {}),
    ...(form.completedOn === ''
      ? { completedOn: 'required' }
      : form.completedOn > todayInIst()
        ? { completedOn: 'future' }
        : {}),
    ...(spent >= MIN_HOURS && spent <= MAX_HOURS ? {} : { hours: 'hours' }),
  };

  const submit = (event: SyntheticEvent) => {
    event.preventDefault();
    setChecked(true);
    if (Object.keys(problems).length > 0) return;
    record.mutate({
      userId,
      data: {
        title: form.title.trim(),
        provider: form.provider.trim(),
        completedOn: form.completedOn,
        minutes: Math.round(spent * 60),
      },
      headers: { 'Idempotency-Key': idempotencyKey },
    });
  };
  const field = (name: keyof typeof EMPTY, input: { type?: string; maxLength?: number; inputMode?: 'decimal' }) => (
    <Field
      id={`${id}-${name}`}
      label={t(`training.form.${name}`)}
      {...(name === 'hours' ? { hint: t('training.form.hoursHint') } : {})}
      error={checked && problems[name] !== undefined ? t(`training.form.problems.${problems[name]}`) : undefined}
      required
    >
      {(control) => (
        <Input
          {...control}
          {...input}
          value={form[name]}
          autoComplete="off"
          onChange={(event) => {
            setForm({ ...form, [name]: event.target.value });
          }}
        />
      )}
    </Field>
  );

  return (
    <form noValidate aria-label={t('training.form.name')} className="flex flex-col gap-4" onSubmit={submit}>
      <div className="grid gap-4 sm:grid-cols-2">
        {field('title', { maxLength: MAX_NAME })}
        {field('provider', { maxLength: MAX_NAME })}
        {field('completedOn', { type: 'date' })}
        {field('hours', { inputMode: 'decimal' })}
      </div>
      {record.error === null ? null : <ProblemAlert problem={record.error} />}
      <Button type="submit" className="w-fit" disabled={record.isPending}>
        {t('training.form.submit')}
      </Button>
    </form>
  );
}

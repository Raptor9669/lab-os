import { ApiProblem, SIGN_IN_AFRESH_PATH } from '@labos/api-client';
import {
  endShift,
  getGetSessionQueryKey,
  getGetThisDeviceQueryKey,
  getGetThisDeviceQueryOptions,
  type ThisDevice,
  useGetThisDevice,
  useStartShift,
  useUnlockShift,
} from '@labos/api-client/platform';
import { formatDateTime } from '@labos/i18n';
import { Alert, Button, Card, CardContent, CardHeader, Field, Input } from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useRouterState } from '@tanstack/react-router';
import { type SyntheticEvent, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { browser } from './browser';
import { useLabClock } from './clock';
import { FullPage } from './full-page';
import { ProblemAlert } from './problem-alert';
import { SignOutButton } from './sign-out';

/*
 * Shared PCs (guide §8.3, ADR-060). The lab admin enrols a PC once; after a full sign-in there,
 * each person sets a PIN, and switching back to them needs only the PIN until their sign-in's
 * session would end.
 */

const PIN_LENGTH = 6;

const THIS_DEVICE_QUERY = { retry: false, staleTime: 60_000, meta: { handlesSignIn: true } } as const;

/** The shared PC this browser is, or an error when it isn't one of the lab's. [enabled] false asks nothing. */
export function useThisDevice(enabled = true) {
  return useGetThisDevice({ query: { enabled, ...THIS_DEVICE_QUERY } });
}

/** Only digits, at most six: what a PIN field keeps of what is typed. */
function pinOf(typed: string): string {
  return typed.replace(/\D/g, '').slice(0, PIN_LENGTH);
}

/** Who is on shift at the PC: choosing yourself and typing your PIN switches back to you. */
export function LockScreen({ device }: { device: ThisDevice }) {
  const { t } = useTranslation('platform');
  const [chosenId, setChosenId] = useState(device.shifts.length === 1 ? device.shifts[0]?.shiftId : undefined);
  const chosen = device.shifts.find((holder) => holder.shiftId === chosenId);

  return (
    <FullPage>
      <Card>
        <CardHeader className="flex flex-col gap-1">
          <h1 className="text-base font-semibold">{t('sharedPcs.lock.title')}</h1>
          <p className="text-sm text-muted-foreground">{t('sharedPcs.lock.body', { name: device.name })}</p>
        </CardHeader>
        <CardContent className="flex flex-col gap-4">
          <ul aria-label={t('sharedPcs.lock.onShift')} className="flex flex-col gap-2">
            {device.shifts.map((holder) => (
              <li key={holder.shiftId}>
                <Button
                  variant={holder.shiftId === chosenId ? 'primary' : 'secondary'}
                  className="w-full justify-start"
                  aria-pressed={holder.shiftId === chosenId}
                  onClick={() => {
                    setChosenId(holder.shiftId);
                  }}
                >
                  {holder.displayName}
                </Button>
              </li>
            ))}
          </ul>
          {chosen === undefined ? null : chosen.triesLeft === 0 ? (
            <Alert tone="warning">{t('sharedPcs.lock.locked', { name: chosen.displayName })}</Alert>
          ) : (
            <UnlockForm
              key={chosen.shiftId}
              shiftId={chosen.shiftId}
              name={chosen.displayName}
              triesLeft={chosen.triesLeft}
            />
          )}
          <div>
            <Button
              variant="ghost"
              onClick={() => {
                browser.leaveFor(SIGN_IN_AFRESH_PATH);
              }}
            >
              {t('sharedPcs.lock.someoneElse')}
            </Button>
          </div>
        </CardContent>
      </Card>
    </FullPage>
  );
}

interface UnlockFormProps {
  shiftId: string;
  name: string;
  triesLeft: number;
}

function UnlockForm({ shiftId, name, triesLeft }: UnlockFormProps) {
  const { t } = useTranslation('platform');
  const queryClient = useQueryClient();
  const [pin, setPin] = useState('');
  const unlock = useUnlockShift({
    mutation: {
      onSuccess: (session) => {
        queryClient.setQueryData(getGetSessionQueryKey(), session);
      },
      onSettled: () => {
        setPin('');
        // Tries left, or who is on shift, may have changed.
        void queryClient.invalidateQueries({ queryKey: getGetThisDeviceQueryKey() });
      },
    },
  });
  const wrong = unlock.error?.code === 'PLATFORM_PIN_WRONG';

  const submit = (event: SyntheticEvent) => {
    event.preventDefault();
    unlock.mutate({ data: { shiftId, pin } });
  };

  return (
    <form className="flex flex-col gap-3" onSubmit={submit}>
      <Field
        id="unlock-pin"
        label={t('sharedPcs.lock.pin', { name })}
        error={wrong ? t('sharedPcs.lock.wrong', { count: triesLeft }) : undefined}
      >
        {(control) => (
          <Input
            {...control}
            type="password"
            inputMode="numeric"
            autoComplete="off"
            maxLength={PIN_LENGTH}
            className="max-w-40 font-mono tracking-widest"
            value={pin}
            onChange={(event) => {
              setPin(pinOf(event.target.value));
            }}
          />
        )}
      </Field>
      {unlock.error === null || wrong ? null : <ProblemAlert problem={unlock.error} />}
      <div>
        <Button type="submit" variant="primary" disabled={pin.length !== PIN_LENGTH || unlock.isPending}>
          {t('sharedPcs.lock.switchTo', { name })}
        </Button>
      </div>
    </form>
  );
}

/**
 * After a full sign-in on a shared PC, asks for a PIN to switch back with. It shows nowhere
 * else, and not once this sign-in has set one.
 */
export function ShiftPrompt() {
  const { t } = useTranslation('platform');
  const clock = useLabClock();
  const device = useThisDevice();
  const [dismissed, setDismissed] = useState(false);
  // Said on the screen it was set on, and not on the next.
  const entry = useRouterState({ select: (state) => state.location.state.__TSR_key });
  const [set, setSet] = useState<{ until: string; entry: string | undefined }>();

  if (set !== undefined && set.entry === entry) {
    return (
      <Alert tone="success" className="mb-4">
        {t('sharedPcs.pin.set', { time: formatDateTime(set.until, clock) })}
      </Alert>
    );
  }
  if (!device.isSuccess || device.data.pinSession !== false || dismissed || set !== undefined) return null;
  if (device.data.yourShift?.fromThisSignIn === true) return null;
  return (
    <SetPin
      deviceName={device.data.name}
      onSet={(until) => {
        setSet({ until, entry });
      }}
      onDismiss={() => {
        setDismissed(true);
      }}
    />
  );
}

interface SetPinProps {
  deviceName: string;
  onSet: (endsAt: string) => void;
  onDismiss: () => void;
}

function SetPin({ deviceName, onSet, onDismiss }: SetPinProps) {
  const { t } = useTranslation('platform');
  const queryClient = useQueryClient();
  const [pin, setPin] = useState('');
  const [again, setAgain] = useState('');
  const [mismatch, setMismatch] = useState(false);
  const start = useStartShift({
    mutation: {
      onSuccess: (shift) => {
        void queryClient.invalidateQueries({ queryKey: getGetThisDeviceQueryKey() });
        onSet(shift.endsAt);
      },
    },
  });
  const reason = start.error?.errorFor('pin');

  const submit = (event: SyntheticEvent) => {
    event.preventDefault();
    setMismatch(pin !== again);
    if (pin === again) start.mutate({ data: { pin } });
  };

  return (
    <section aria-labelledby="shift-prompt" className="mb-4 rounded-md border border-border bg-info-soft p-4">
      <h2 id="shift-prompt" className="font-medium">
        {t('sharedPcs.pin.title', { name: deviceName })}
      </h2>
      <p className="mt-1 text-sm text-muted-foreground">{t('sharedPcs.pin.body')}</p>
      <form className="mt-3 flex flex-wrap items-end gap-3" onSubmit={submit}>
        <Field
          id="shift-pin"
          label={t('sharedPcs.pin.pin')}
          hint={t('sharedPcs.pin.hint')}
          error={
            reason === undefined ? undefined : t(`sharedPcs.pin.problems.${reason === 'Weak' ? 'Weak' : 'Format'}`)
          }
        >
          {(control) => (
            <Input
              {...control}
              type="password"
              inputMode="numeric"
              autoComplete="off"
              maxLength={PIN_LENGTH}
              className="max-w-40 font-mono tracking-widest"
              value={pin}
              onChange={(event) => {
                setPin(pinOf(event.target.value));
              }}
            />
          )}
        </Field>
        <Field
          id="shift-pin-again"
          label={t('sharedPcs.pin.again')}
          error={mismatch ? t('sharedPcs.pin.problems.Mismatch') : undefined}
        >
          {(control) => (
            <Input
              {...control}
              type="password"
              inputMode="numeric"
              autoComplete="off"
              maxLength={PIN_LENGTH}
              className="max-w-40 font-mono tracking-widest"
              value={again}
              onChange={(event) => {
                setAgain(pinOf(event.target.value));
              }}
            />
          )}
        </Field>
        <Button
          type="submit"
          variant="primary"
          disabled={pin.length !== PIN_LENGTH || again.length !== PIN_LENGTH || start.isPending}
        >
          {t('sharedPcs.pin.submit')}
        </Button>
        <Button variant="ghost" onClick={onDismiss}>
          {t('sharedPcs.pin.notNow')}
        </Button>
      </form>
      {start.error === null || reason !== undefined ? null : (
        <div className="mt-3">
          <ProblemAlert problem={start.error} />
        </div>
      )}
    </section>
  );
}

/**
 * Signing out, and on a shared PC where the person has a shift, switching user too: that signs
 * out as well, Keycloak included, but keeps the shift, so their PIN brings them back. Signing
 * out there ends the shift first.
 */
export function SessionActions() {
  const { t } = useTranslation('platform');
  const queryClient = useQueryClient();
  const device = useThisDevice();

  // Decided when pressed, not when drawn: the PC may not have answered yet.
  const endShiftIfAny = async () => {
    const here = await queryClient
      .query({ ...getGetThisDeviceQueryOptions(), ...THIS_DEVICE_QUERY })
      .catch((error: unknown) => {
        // Not a shared PC of the lab, so there is no shift to end.
        if (error instanceof ApiProblem && error.status === 401) return undefined;
        throw error;
      });
    if (here?.yourShift !== undefined) await endShift();
  };

  return (
    <>
      {device.data?.yourShift === undefined ? null : <SignOutButton label={t('sharedPcs.switchUser')} />}
      <SignOutButton before={endShiftIfAny} />
    </>
  );
}

import { newIdempotencyKey } from '@labos/api-client';
import { latestProblem, useOutcome } from '@labos/api-client/outcomes';
import {
  getListLabSupportSessionsQueryKey,
  type Lab,
  type SupportSession,
  useEndLabSupportSession,
  useEnterLab,
  useListLabSupportSessions,
  useRequestSupportSession,
  useWithdrawSupportSession,
} from '@labos/api-client/saas';
import { formatDateTime } from '@labos/i18n';
import {
  Alert,
  Badge,
  type BadgeProps,
  Button,
  Card,
  CardContent,
  CardHeader,
  CardTitle,
  Field,
  Select,
  Textarea,
} from '@labos/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { browser } from '../../app/browser';
import { ProblemAlert } from '../../app/problem-alert';
import { useCan } from '../../app/session';
import { SupportPermissions } from './permissions';

/** The durations an operator may ask for, in minutes: 15 to 240 (ADR-089). */
const DURATIONS = [15, 30, 60, 120, 240] as const;
const MAX_REASON = 500;

const STATE_TONES: Record<SupportSession['state'], BadgeProps['tone']> = {
  requested: 'warning',
  active: 'success',
  lapsed: 'neutral',
  refused: 'neutral',
  withdrawn: 'neutral',
  ended: 'neutral',
};

/**
 * Support sessions with one lab: an operator asks the lab admin to let them see the lab, read-only,
 * then opens the lab's staff web for as long as the session lasts (ADR-089).
 */
export function SupportSessions({ lab }: { lab: Lab }) {
  const { t } = useTranslation(['ops', 'common']);
  const headingId = useId();
  const queryClient = useQueryClient();
  const canRequest = useCan(SupportPermissions.request);
  const sessions = useListLabSupportSessions(lab.id);
  const [message, setMessage] = useOutcome();
  const refresh = () => void queryClient.invalidateQueries({ queryKey: getListLabSupportSessionsQueryKey(lab.id) });
  const withdraw = useWithdrawSupportSession({
    mutation: {
      onSuccess: () => {
        setMessage(t('lab.support.withdrawn'));
        refresh();
      },
      onError: refresh,
    },
  });
  const end = useEndLabSupportSession({
    mutation: {
      onSuccess: () => {
        setMessage(t('lab.support.ended'));
        refresh();
      },
      onError: refresh,
    },
  });
  const enter = useEnterLab({ mutation: { onError: refresh } });
  const busy = withdraw.isPending || end.isPending || enter.isPending;
  const failure = latestProblem(withdraw, end, enter);

  const open = (session: SupportSession) => {
    setMessage(undefined);
    // Opened on the click itself, so no pop-up blocker stops it, and pointed at the lab once the link is ready.
    const tab = browser.openTab();
    if (tab === undefined) {
      setMessage(t('lab.support.popUpBlocked'));
      return;
    }
    enter.mutate(
      { labId: lab.id, sessionId: session.id },
      {
        onSuccess: (entry) => {
          tab.go(entry.url);
        },
        onError: () => {
          tab.close();
        },
      },
    );
  };

  return (
    <Card aria-labelledby={headingId}>
      <CardHeader>
        <CardTitle id={headingId}>{t('lab.support.title')}</CardTitle>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        <p className="text-sm text-muted-foreground">{t('lab.support.intro')}</p>
        {message === undefined ? null : <Alert tone="success">{message}</Alert>}
        {failure === null ? null : <ProblemAlert problem={failure} />}
        {sessions.isError ? (
          <ProblemAlert problem={sessions.error} onRetry={() => void sessions.refetch()} />
        ) : sessions.isPending ? (
          <p className="text-muted-foreground">{t('common:status.loading')}</p>
        ) : sessions.data.items.length === 0 ? (
          <p className="text-sm">{t('lab.support.none')}</p>
        ) : (
          <ul className="flex flex-col divide-y divide-border">
            {sessions.data.items.map((session) => (
              <li key={session.id} className="flex flex-wrap items-start justify-between gap-3 py-3">
                <div className="flex flex-col gap-1 text-sm">
                  <span className="flex items-center gap-2">
                    <Badge tone={STATE_TONES[session.state]}>{t(`lab.support.states.${session.state}`)}</Badge>
                    <span>
                      {t('lab.support.asked', {
                        name: session.operatorName,
                        time: formatDateTime(session.requestedAt, '24h'),
                        count: session.minutes,
                      })}
                    </span>
                  </span>
                  <span className="break-words">{session.reason}</span>
                  {session.state === 'active' && session.endsAt !== undefined ? (
                    <span className="text-muted-foreground">
                      {t('lab.support.endsAt', { time: formatDateTime(session.endsAt, '24h') })}
                    </span>
                  ) : null}
                </div>
                {canRequest ? (
                  <span className="flex gap-2">
                    {session.state === 'requested' ? (
                      <Button
                        size="sm"
                        variant="ghost"
                        disabled={busy}
                        onClick={() => {
                          setMessage(undefined);
                          withdraw.mutate({ labId: lab.id, sessionId: session.id });
                        }}
                      >
                        {t('lab.support.withdraw')}
                      </Button>
                    ) : null}
                    {session.state === 'active' ? (
                      <>
                        <Button
                          size="sm"
                          disabled={busy}
                          onClick={() => {
                            open(session);
                          }}
                        >
                          {t('lab.support.open')}
                        </Button>
                        <Button
                          size="sm"
                          variant="secondary"
                          disabled={busy}
                          onClick={() => {
                            setMessage(undefined);
                            end.mutate({ labId: lab.id, sessionId: session.id });
                          }}
                        >
                          {t('lab.support.end')}
                        </Button>
                      </>
                    ) : null}
                  </span>
                ) : null}
              </li>
            ))}
          </ul>
        )}
        {canRequest ? (
          <RequestForm
            lab={lab}
            onRequested={() => {
              setMessage(t('lab.support.requested'));
              refresh();
            }}
          />
        ) : null}
      </CardContent>
    </Card>
  );
}

/** Asks the lab admin for a read-only session, with a reason they will read and a duration. */
function RequestForm({ lab, onRequested }: { lab: Lab; onRequested: () => void }) {
  const { t } = useTranslation('ops');
  const [reason, setReason] = useState('');
  const [minutes, setMinutes] = useState<number>(30);
  const [reasonError, setReasonError] = useState<string>();
  const attempt = useRef<{ body: string; key: string }>(undefined);
  const request = useRequestSupportSession({
    mutation: {
      onSuccess: () => {
        attempt.current = undefined;
        setReason('');
        onRequested();
      },
    },
  });

  return (
    <form
      aria-label={t('lab.support.request')}
      className="flex flex-col gap-3 border-t border-border pt-4"
      noValidate
      onSubmit={(event) => {
        event.preventDefault();
        const trimmed = reason.trim();
        if (trimmed === '') {
          setReasonError(t('lab.support.reasonRequired'));
          return;
        }
        setReasonError(undefined);
        const data = { scope: 'read-only' as const, reason: trimmed, minutes };
        const body = JSON.stringify(data);
        // A retry of the same request is the same request; anything changed is a new one.
        if (attempt.current?.body !== body) attempt.current = { body, key: newIdempotencyKey() };
        request.mutate({ labId: lab.id, data, headers: { 'Idempotency-Key': attempt.current.key } });
      }}
    >
      <Field
        id="support-reason"
        label={t('lab.support.reason')}
        hint={t('lab.support.reasonHint')}
        required
        {...(reasonError === undefined ? {} : { error: reasonError })}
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
      <Field id="support-minutes" label={t('lab.support.minutes')} hint={t('lab.support.scopeHint')}>
        {(control) => (
          <Select
            {...control}
            value={minutes}
            onChange={(event) => {
              setMinutes(Number(event.target.value));
            }}
          >
            {DURATIONS.map((duration) => (
              <option key={duration} value={duration}>
                {t('lab.support.duration', { count: duration })}
              </option>
            ))}
          </Select>
        )}
      </Field>
      {request.error === null ? null : <ProblemAlert problem={request.error} />}
      <Button type="submit" variant="secondary" className="w-fit" disabled={request.isPending}>
        {request.isPending ? t('lab.support.requesting') : t('lab.support.request')}
      </Button>
    </form>
  );
}

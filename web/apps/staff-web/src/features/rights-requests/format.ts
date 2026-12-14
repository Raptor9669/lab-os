import type {
  RequestOutcome,
  RequestStatus,
  RequestTimer,
  RetentionReason,
  RightsRequest,
} from '@labos/api-client/consent';

/** How each deadline stands out: an overdue request is the one to act on first. */
export const timerTones = {
  on_time: 'neutral',
  due_soon: 'warning',
  overdue: 'danger',
} as const satisfies Record<RequestTimer, string>;

/** A request waiting for its identity check is the desk's or the admin's next step. */
export const statusTones = {
  received: 'warning',
  in_progress: 'info',
  closed: 'neutral',
} as const satisfies Record<RequestStatus, string>;

export const outcomeTones = {
  completed: 'success',
  'partly-completed': 'warning',
  refused: 'neutral',
} as const satisfies Record<RequestOutcome, string>;

/** Where [request] stands, for its badge: its outcome once closed, else its deadline, else its status. */
export function standing(
  request: RightsRequest,
):
  | { kind: 'outcome'; value: RequestOutcome }
  | { kind: 'timer'; value: RequestTimer }
  | { kind: 'status'; value: RequestStatus } {
  if (request.closure !== undefined) return { kind: 'outcome', value: request.closure.outcome };
  if (request.timer !== undefined && request.timer !== 'on_time') return { kind: 'timer', value: request.timer };
  return { kind: 'status', value: request.status };
}

/** [reason]'s texts in [language], else in English, which every entry has. */
export function reasonIn(reason: RetentionReason, language: string): { record: string; period: string; basis: string } {
  const pick = (texts: Record<string, string>) => texts[language] ?? texts['en'] ?? '';
  return { record: pick(reason.record), period: pick(reason.period), basis: pick(reason.basis) };
}

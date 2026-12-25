import type { Breach, BreachObligation, BreachObligationStatus } from '@labos/api-client/consent';

/** How each duty stands out: an overdue one is the one to act on first. */
export const obligationTones = {
  due: 'warning',
  overdue: 'danger',
  done: 'success',
  not_required: 'neutral',
} as const satisfies Record<BreachObligationStatus, string>;

/** The duties CERT-In and the Board are told of outside Lab OS, which the admin records as done. */
export const RECORDED_OUTSIDE = ['cert_in', 'board_intimation', 'board_report'] as const;
export type RecordedOutside = (typeof RECORDED_OUTSIDE)[number];

/** Whether [obligation] is still to be done. */
export function outstanding(obligation: BreachObligation): boolean {
  return obligation.status === 'due' || obligation.status === 'overdue';
}

/** The duty to act on next: an overdue one first, then one due without delay, which has no time of its own, then the one due soonest. */
export function nextDuty(breach: Breach): BreachObligation | undefined {
  const due = breach.obligations.filter(outstanding);
  return (
    due.find((obligation) => obligation.status === 'overdue') ??
    due.find((obligation) => obligation.dueAt === undefined) ??
    due.sort(byDueAt)[0]
  );
}

function byDueAt(a: BreachObligation, b: BreachObligation): number {
  return (a.dueAt ?? '').localeCompare(b.dueAt ?? '');
}

/** Patient numbers typed as a list, one a line or separated by commas or spaces: each once, in capitals. */
export function patientNumbers(text: string): string[] {
  return [
    ...new Set(
      text
        .split(/[\s,;]+/)
        .map((each) => each.trim().toUpperCase())
        .filter((each) => each !== ''),
    ),
  ];
}

/** A patient number as the lab prints it: P and at least eight digits. */
export const PATIENT_NUMBER = /^P\d{8,}$/;

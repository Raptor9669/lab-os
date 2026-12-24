import type { Patient } from '@labos/api-client/identity';

/** The longest name the record keeps, as the API has it. */
export const MAX_GUARDIAN_NAME = 100;

/**
 * The numbers on a patient's record that can confirm their choices (ADR-132): any of them, but for
 * a child only a parent's or a guardian's, who chooses for them.
 */
export function confirmingContacts(patient: Patient, child: boolean): Patient['contacts'] {
  return child
    ? patient.contacts.filter(({ relationship }) => relationship === 'parent' || relationship === 'guardian')
    : patient.contacts;
}

/** Whether a guardian may choose for this patient: for every child, and for an adult with a guardian's number. */
export function guardianMayChoose(patient: Patient, child: boolean): boolean {
  return child || patient.contacts.some(({ relationship }) => relationship === 'guardian');
}

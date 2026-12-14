/** The patients screen's one input, whichever way the lab finds patients, for the find-patient shortcut. */
export const SEARCH_INPUT_ID = 'patient-search';

/** Puts the cursor in the patients screen's input, for the find-patient shortcut. */
export function focusPatientSearch(): void {
  const input = document.getElementById(SEARCH_INPUT_ID);
  if (input instanceof HTMLInputElement) {
    input.focus();
    input.select();
  }
}

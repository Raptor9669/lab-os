/**
 * Puts the cursor back in a scan field with what it holds selected, so the next scan or keystroke
 * replaces an ID that was refused instead of adding to it.
 */
export function readyForNextScan(input: HTMLInputElement | null): void {
  input?.focus();
  input?.select();
}

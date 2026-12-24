const GRAMS_IN_KG = 1000;
const MAX_GRAMS = 100_000;

/** A weight typed in kilograms, to the gram, in whole grams; null when it isn't one a bag can have. */
export function gramsOf(kilograms: string): number | null {
  const typed = kilograms.trim();
  if (!/^\d{1,3}(\.\d{1,3})?$/.test(typed)) return null;
  const grams = Math.round(Number(typed) * GRAMS_IN_KG);
  return grams >= 1 && grams <= MAX_GRAMS ? grams : null;
}

/** [grams] in kilograms, to the gram, as the register prints it. */
export function kilogramsOf(grams: number): string {
  return (grams / GRAMS_IN_KG).toFixed(3);
}

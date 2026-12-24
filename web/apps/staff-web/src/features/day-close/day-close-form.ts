import type { DayTakings, NewDayClose } from '@labos/api-client/billing';
import { parseRupees } from '@labos/i18n';
import { z } from 'zod';

/** A reason for a difference: at most this many characters (server: DayCloseTerms). */
export const MAX_CLOSE_REASON = 200;

/** A name cash is handed to: at most this many characters (server: DayCloseTerms). */
export const MAX_HANDED_TO = 100;

/**
 * The close as typed, in rupees: the float the till started with, the cash in the drawer, the UPI the
 * lab's UPI app shows and the card machine's total, why they differ, and what became of the cash
 * (ADR-139): banked, handed over to someone, and the rest left in the till.
 */
export interface DayCloseValues {
  float: string;
  cash: string;
  upi: string;
  card: string;
  reason: string;
  banked: string;
  handedOver: string;
  handedOverTo: string;
}

const validationKeys = [
  'floatInvalid',
  'cashRequired',
  'cashInvalid',
  'upiRequired',
  'upiInvalid',
  'cardRequired',
  'cardInvalid',
  'reasonRequired',
  'reasonTooLong',
  'bankedInvalid',
  'bankedMoreThanCounted',
  'handedOverInvalid',
  'handedOverToRequired',
] as const;
export type DayCloseValidationKey = (typeof validationKeys)[number];

export function isDayCloseValidationKey(value: string): value is DayCloseValidationKey {
  return validationKeys.some((key) => key === value);
}

/** The form's field and message for an error the server named; null for one it can't place. */
export function serverDayCloseError(
  field: string,
  code: string,
): { field: 'reason' | 'banked' | 'handedOverTo'; message: DayCloseValidationKey } | null {
  if (field === 'bankedCashPaise' && code === 'MoreThanCounted') {
    return { field: 'banked', message: 'bankedMoreThanCounted' };
  }
  if (field === 'handedOverTo' && code === 'Required') {
    return { field: 'handedOverTo', message: 'handedOverToRequired' };
  }
  if (field === 'reason' && code === 'Required') return { field: 'reason', message: 'reasonRequired' };
  if (field === 'reason' && code === 'Size') return { field: 'reason', message: 'reasonTooLong' };
  return null;
}

/** The paise of an amount left empty, which is nothing, or typed; undefined when it isn't rupees. */
function paiseOr0(typed: string): number | undefined {
  return typed.trim() === '' ? 0 : parseRupees(typed);
}

/** The amounts counted, as typed, with the float the cash started from. */
type CountedValues = Pick<DayCloseValues, 'float' | 'cash' | 'upi' | 'card'>;

/**
 * Counted less expected, in paise, for cash, UPI and cards; undefined for an amount not yet typed as
 * one. The till is expected to hold its float as well as what the records show.
 */
export function differences(
  values: CountedValues,
  takings: Pick<DayTakings, 'expectedCashPaise' | 'expectedUpiPaise' | 'expectedCardPaise'>,
): Record<Exclude<keyof CountedValues, 'float'>, number | undefined> {
  const float = paiseOr0(values.float);
  const cash = parseRupees(values.cash);
  const upi = parseRupees(values.upi);
  const card = parseRupees(values.card);
  return {
    cash: cash === undefined || float === undefined ? undefined : cash - float - takings.expectedCashPaise,
    upi: upi === undefined ? undefined : upi - takings.expectedUpiPaise,
    card: card === undefined ? undefined : card - takings.expectedCardPaise,
  };
}

/** Whether what was counted differs from what [takings] expect, so the close needs a reason. */
export function differs(values: CountedValues, takings: DayTakings): boolean {
  return Object.values(differences(values, takings)).some((difference) => (difference ?? 0) !== 0);
}

/** What is left in the till once cash is banked and handed over, in paise; undefined until each is rupees. */
export function cashLeft(values: Pick<DayCloseValues, 'cash' | 'banked' | 'handedOver'>): number | undefined {
  const cash = parseRupees(values.cash);
  const banked = paiseOr0(values.banked);
  const handedOver = paiseOr0(values.handedOver);
  return cash === undefined || banked === undefined || handedOver === undefined
    ? undefined
    : cash - banked - handedOver;
}

/**
 * Checks the close of [date] at [siteId] against what [takings] expect, and turns it into the close
 * to make: whole paise counted, and a reason exactly when the count differs (ADR-056), or always when
 * a supervisor closes someone else's day (ADR-139).
 */
export function dayCloseSchema(siteId: string, date: string, takings: DayTakings, forSomeoneElse = false) {
  return z
    .object({
      float: z.string(),
      cash: z.string(),
      upi: z.string(),
      card: z.string(),
      reason: z.string(),
      banked: z.string(),
      handedOver: z.string(),
      handedOverTo: z.string(),
    })
    .superRefine((values, context) => {
      const issue = (path: keyof DayCloseValues, message: DayCloseValidationKey) => {
        context.addIssue({ code: 'custom', path: [path], message });
      };
      if (paiseOr0(values.float) === undefined) issue('float', 'floatInvalid');
      if (values.cash.trim() === '') issue('cash', 'cashRequired');
      else if (parseRupees(values.cash) === undefined) issue('cash', 'cashInvalid');
      if (values.upi.trim() === '') issue('upi', 'upiRequired');
      else if (parseRupees(values.upi) === undefined) issue('upi', 'upiInvalid');
      if (values.card.trim() === '') issue('card', 'cardRequired');
      else if (parseRupees(values.card) === undefined) issue('card', 'cardInvalid');
      if (paiseOr0(values.banked) === undefined) issue('banked', 'bankedInvalid');
      if (paiseOr0(values.handedOver) === undefined) issue('handedOver', 'handedOverInvalid');
      if ((cashLeft(values) ?? 0) < 0) issue('banked', 'bankedMoreThanCounted');
      if ((paiseOr0(values.handedOver) ?? 0) > 0 && values.handedOverTo.trim() === '') {
        issue('handedOverTo', 'handedOverToRequired');
      }
      if (!forSomeoneElse && !differs(values, takings)) return;
      const reason = values.reason.trim();
      if (reason === '') issue('reason', 'reasonRequired');
      else if (reason.length > MAX_CLOSE_REASON) issue('reason', 'reasonTooLong');
    })
    .transform((values): NewDayClose => {
      const handedOverPaise = paiseOr0(values.handedOver) ?? 0;
      const close: NewDayClose = {
        siteId,
        date,
        countedCashPaise: parseRupees(values.cash) ?? 0,
        countedUpiPaise: parseRupees(values.upi) ?? 0,
        countedCardPaise: parseRupees(values.card) ?? 0,
        openingFloatPaise: paiseOr0(values.float) ?? 0,
        bankedCashPaise: paiseOr0(values.banked) ?? 0,
        ...(handedOverPaise === 0 ? {} : { handedOverPaise, handedOverTo: values.handedOverTo.trim() }),
      };
      return forSomeoneElse || differs(values, takings) ? { ...close, reason: values.reason.trim() } : close;
    });
}

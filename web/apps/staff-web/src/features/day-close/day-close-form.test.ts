import type { DayTakings } from '@labos/api-client/billing';
import { describe, expect, it } from 'vitest';
import { dayCloseSchema, differences, differs, serverDayCloseError } from './day-close-form';

const takings: DayTakings = {
  cashInPaise: 30_000,
  cashOutPaise: 5_000,
  upiInPaise: 5_050,
  upiOutPaise: 0,
  expectedCashPaise: 25_000,
  expectedUpiPaise: 5_050,
  cardInPaise: 0,
  cardOutPaise: 0,
  bankInPaise: 0,
  bankOutPaise: 0,
  expectedCardPaise: 0,
  billsCount: 1,
  billedPaise: 45_000,
  discountsPaise: 0,
  duesPaise: 10_000,
  fromAdvancesPaise: 0,
  refundsCount: 1,
};
const till = { float: '', banked: '', handedOver: '', handedOverTo: '' };
const schema = dayCloseSchema('site-1', '2026-12-17', takings);

describe('the day-end close form', () => {
  it('closes a count that matches without a reason', () => {
    expect(schema.parse({ ...till, cash: '250', upi: '50.50', card: '0', reason: 'ignored' })).toEqual({
      siteId: 'site-1',
      date: '2026-12-17',
      countedCashPaise: 25_000,
      countedUpiPaise: 5_050,
      countedCardPaise: 0,
      openingFloatPaise: 0,
      bankedCashPaise: 0,
    });
  });

  it('needs a reason, at most 200 characters, when the count differs', () => {
    const short = schema.safeParse({ ...till, cash: '240', upi: '50.50', card: '0', reason: ' ' });
    expect(short.error?.issues.map((issue) => issue.message)).toEqual(['reasonRequired']);
    const long = schema.safeParse({ ...till, cash: '240', upi: '50.50', card: '0', reason: 'x'.repeat(201) });
    expect(long.error?.issues.map((issue) => issue.message)).toEqual(['reasonTooLong']);
    expect(schema.parse({ ...till, cash: '240', upi: '50.50', card: '0', reason: ' Change short ' })).toMatchObject({
      countedCashPaise: 24_000,
      reason: 'Change short',
    });
  });

  it('needs both amounts, as rupees', () => {
    const result = schema.safeParse({ ...till, cash: '', upi: '12.345', card: '0', reason: '' });
    expect(result.error?.issues.map((issue) => [issue.path[0], issue.message])).toEqual([
      ['cash', 'cashRequired'],
      ['upi', 'upiInvalid'],
    ]);
  });

  it('[REQ-BILL-018] counts the card machine, and needs a reason when it differs', () => {
    const card = dayCloseSchema('site-1', '2026-12-17', { ...takings, expectedCardPaise: 15_050 });
    const typed = { ...till, cash: '250', upi: '50.50', reason: '' };
    expect(card.parse({ ...typed, card: '150.50' })).toMatchObject({ countedCardPaise: 15_050 });
    expect(card.safeParse({ ...typed, card: '0' }).error?.issues.map((issue) => issue.message)).toEqual([
      'reasonRequired',
    ]);
    expect(card.safeParse({ ...typed, card: '' }).error?.issues.map((issue) => issue.message)).toContain(
      'cardRequired',
    );
  });

  it('works out each difference as counted less expected', () => {
    expect(differences({ ...till, cash: '260', upi: '', card: '0' }, takings)).toEqual({
      cash: 1_000,
      upi: undefined,
      card: 0,
    });
    expect(differs({ ...till, cash: '250', upi: '50.50', card: '0' }, takings)).toBe(false);
    expect(differs({ ...till, cash: '250', upi: '0', card: '0' }, takings)).toBe(true);
  });

  it('[REQ-BILL-028] counts the float out of the cash, and splits what is left', () => {
    const typed = { cash: '750', upi: '50.50', card: '0', reason: '', float: '500', handedOverTo: ' Accounts Tester ' };
    expect(schema.parse({ ...typed, banked: '200', handedOver: '50' })).toMatchObject({
      openingFloatPaise: 50_000,
      bankedCashPaise: 20_000,
      handedOverPaise: 5_000,
      handedOverTo: 'Accounts Tester',
    });
    expect(
      schema
        .safeParse({ ...typed, banked: '750', handedOver: '1', handedOverTo: '' })
        .error?.issues.map((i) => i.message),
    ).toEqual(['bankedMoreThanCounted', 'handedOverToRequired']);
    expect(schema.safeParse({ ...typed, float: 'x', banked: '', handedOver: '' }).success).toBe(false);
  });

  it("[REQ-BILL-028] always needs why someone else's day is closed", () => {
    const theirs = dayCloseSchema('site-1', '2026-12-17', takings, true);
    const typed = { ...till, cash: '250', upi: '50.50', card: '0' };
    expect(theirs.safeParse({ ...typed, reason: '' }).error?.issues[0]?.message).toBe('reasonRequired');
    expect(theirs.parse({ ...typed, reason: 'Left the lab' })).toMatchObject({ reason: 'Left the lab' });
  });

  it('places the reasons the server gives', () => {
    expect(serverDayCloseError('reason', 'Required')).toEqual({ field: 'reason', message: 'reasonRequired' });
    expect(serverDayCloseError('date', 'Future')).toBeNull();
  });
});

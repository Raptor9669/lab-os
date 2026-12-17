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
  billsCount: 1,
  billedPaise: 45_000,
  discountsPaise: 0,
  duesPaise: 10_000,
  fromAdvancesPaise: 0,
  refundsCount: 1,
};
const schema = dayCloseSchema('site-1', '2026-12-17', takings);

describe('the day-end close form', () => {
  it('closes a count that matches without a reason', () => {
    expect(schema.parse({ cash: '250', upi: '50.50', reason: 'ignored' })).toEqual({
      siteId: 'site-1',
      date: '2026-12-17',
      countedCashPaise: 25_000,
      countedUpiPaise: 5_050,
    });
  });

  it('needs a reason, at most 200 characters, when the count differs', () => {
    const short = schema.safeParse({ cash: '240', upi: '50.50', reason: ' ' });
    expect(short.error?.issues.map((issue) => issue.message)).toEqual(['reasonRequired']);
    const long = schema.safeParse({ cash: '240', upi: '50.50', reason: 'x'.repeat(201) });
    expect(long.error?.issues.map((issue) => issue.message)).toEqual(['reasonTooLong']);
    expect(schema.parse({ cash: '240', upi: '50.50', reason: ' Change short ' })).toMatchObject({
      countedCashPaise: 24_000,
      reason: 'Change short',
    });
  });

  it('needs both amounts, as rupees', () => {
    const result = schema.safeParse({ cash: '', upi: '12.345', reason: '' });
    expect(result.error?.issues.map((issue) => [issue.path[0], issue.message])).toEqual([
      ['cash', 'cashRequired'],
      ['upi', 'upiInvalid'],
    ]);
  });

  it('works out each difference as counted less expected', () => {
    expect(differences({ cash: '260', upi: '' }, takings)).toEqual({ cash: 1_000, upi: undefined });
    expect(differs({ cash: '250', upi: '50.50' }, takings)).toBe(false);
    expect(differs({ cash: '250', upi: '0' }, takings)).toBe(true);
  });

  it('places the reasons the server gives', () => {
    expect(serverDayCloseError('reason', 'Required')).toEqual({ field: 'reason', message: 'reasonRequired' });
    expect(serverDayCloseError('date', 'Future')).toBeNull();
  });
});

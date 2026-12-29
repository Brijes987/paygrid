import { describe, expect, it } from 'vitest';
import { balanceNote, disputeNote, disputeTone, heldTotals, buildTrack, formatMoney, nextActions, pageLabel, payoutTone, toMinorUnits } from './format.js';

describe('money', () => {
  it('formats minor units', () => {
    expect(formatMoney(123456, 'INR')).toBe('₹1,234.56');
    expect(formatMoney(5, 'USD')).toBe('$0.05');
  });
  it('parses user input to minor units', () => {
    expect(toMinorUnits('12.5')).toBe(1250);
    expect(toMinorUnits('0.07')).toBe(7);
    expect(toMinorUnits('19.99')).toBe(1999);
    expect(toMinorUnits('1,000')).toBeNull();
    expect(toMinorUnits('-5')).toBeNull();
    expect(toMinorUnits('0')).toBeNull();
    expect(toMinorUnits('1.234')).toBeNull();
    expect(toMinorUnits('')).toBeNull();
  });
});

describe('paging', () => {
  it('labels ranges', () => {
    expect(pageLabel(0, 20, 57)).toBe('1–20 of 57');
    expect(pageLabel(2, 20, 57)).toBe('41–57 of 57');
    expect(pageLabel(0, 20, 0)).toBe('No payments');
  });
});

describe('actions and track', () => {
  it('offers only legal next steps', () => {
    expect(nextActions('CREATED').map((a) => a.to)).toEqual(['authorize', 'fail']);
    expect(nextActions('AUTHORIZED').map((a) => a.to)).toEqual(['capture', 'fail']);
    expect(nextActions('CAPTURED').map((a) => a.to)).toEqual(['refund']);
    expect(nextActions('FAILED')).toEqual([]);
    expect(nextActions('REFUNDED')).toEqual([]);
  });
  it('marks progress along the track', () => {
    const t = buildTrack('AUTHORIZED', [
      { to: 'CREATED', at: 't1' }, { to: 'AUTHORIZED', at: 't2' }]);
    expect(t.map((s) => s.state)).toEqual(['done', 'current', 'todo']);
  });
  it('shows a failed payment as an end state', () => {
    const t = buildTrack('FAILED', [{ to: 'CREATED', at: 't1' }, { to: 'FAILED', at: 't2' }]);
    expect(t.at(-1)).toMatchObject({ status: 'FAILED', state: 'end', at: 't2' });
    expect(t[0].state).toBe('done');
    expect(t[2].state).toBe('todo');
  });
});

describe('payouts', () => {
  it('colours statuses', () => {
    expect(payoutTone('SETTLED')).toBe('s-captured');
    expect(payoutTone('SENT')).toBe('s-authorized');
    expect(payoutTone('FAILED')).toBe('s-failed');
    expect(payoutTone('PENDING')).toBe('s-created');
  });
  it('explains the balance in one sentence', () => {
    const base = { currency: 'INR', minimumPayout: 100 };
    expect(balanceNote({ ...base, payableBalance: null })).toMatch(/not available/);
    expect(balanceNote({ ...base, payableBalance: 0 })).toMatch(/Nothing/);
    expect(balanceNote({ ...base, payableBalance: 50 })).toMatch(/wait until they grow/);
    expect(balanceNote({ ...base, payableBalance: 5000 })).toMatch(/next daily payout/);
  });
});

describe('disputes', () => {
  it('colours statuses', () => {
    expect(disputeTone('WON')).toBe('s-captured');
    expect(disputeTone('LOST')).toBe('s-failed');
    expect(disputeTone('NEEDS_RESPONSE')).toBe('s-authorized');
    expect(disputeTone('UNDER_REVIEW')).toBe('s-created');
  });
  it('adds up only the open disputes, per currency', () => {
    const rows = [
      { status: 'NEEDS_RESPONSE', currency: 'INR', amount: 30000 },
      { status: 'UNDER_REVIEW', currency: 'INR', amount: 5000 },
      { status: 'WON', currency: 'INR', amount: 99999 },
      { status: 'LOST', currency: 'INR', amount: 99999 },
      { status: 'NEEDS_RESPONSE', currency: 'USD', amount: 700 }
    ];
    expect(heldTotals(rows)).toEqual([{ currency: 'INR', amount: 35000 }, { currency: 'USD', amount: 700 }]);
    expect(heldTotals([])).toEqual([]);
  });
  it('says what happened to the money', () => {
    expect(disputeNote({ status: 'WON', currency: 'INR', amount: 30000 })).toMatch(/returned to your balance/);
    expect(disputeNote({ status: 'LOST', currency: 'INR', amount: 30000 })).toMatch(/went back to the customer/);
    expect(disputeNote({ status: 'NEEDS_RESPONSE', currency: 'INR', amount: 30000 })).toMatch(/on hold/);
  });
});

const DIGITS = { INR: 2, USD: 2, EUR: 2 };

/** Amounts are stored in minor units (paise, cents). 123456 INR -> "₹1,234.56". */
export function formatMoney(minor, currency) {
  const d = DIGITS[currency] ?? 2;
  return new Intl.NumberFormat(currency === 'INR' ? 'en-IN' : 'en-US', {
    style: 'currency', currency, minimumFractionDigits: d, maximumFractionDigits: d
  }).format(minor / 10 ** d);
}

/** "12.50" -> 1250. Returns null for anything that is not a positive amount with at most 2 decimals. */
export function toMinorUnits(text) {
  const t = String(text).trim();
  if (!/^\d+(\.\d{1,2})?$/.test(t)) return null;
  const minor = Math.round(parseFloat(t) * 100);
  return minor > 0 ? minor : null;
}

export function shortId(id) {
  return id ? id.slice(0, 8) : '';
}

const DAY = new Intl.DateTimeFormat('en-GB', { day: '2-digit', month: 'short' });
const CLOCK = new Intl.DateTimeFormat('en-GB', { hour: '2-digit', minute: '2-digit', hour12: false });

export function formatTime(iso) {
  if (!iso) return '';
  const d = new Date(iso);
  return `${DAY.format(d)}, ${CLOCK.format(d)}`;
}

export function pageLabel(page, size, total) {
  if (total === 0) return 'No payments';
  const from = page * size + 1;
  const to = Math.min(total, (page + 1) * size);
  return `${from}–${to} of ${total}`;
}

export const STATUSES = ['CREATED', 'AUTHORIZED', 'CAPTURED', 'FAILED', 'REFUNDED'];

export const STATUS_LABEL = {
  CREATED: 'Created', AUTHORIZED: 'Authorized', CAPTURED: 'Captured', FAILED: 'Failed', REFUNDED: 'Refunded'
};

/** What the merchant can do next. Mirrors PaymentStatus.canTransitionTo on the server, which stays the authority. */
export function nextActions(status) {
  switch (status) {
    case 'CREATED': return [{ to: 'authorize', label: 'Authorize' }, { to: 'fail', label: 'Mark as failed', danger: true }];
    case 'AUTHORIZED': return [{ to: 'capture', label: 'Capture' }, { to: 'fail', label: 'Mark as failed', danger: true }];
    case 'CAPTURED': return [{ to: 'refund', label: 'Refund', danger: true }];
    default: return [];
  }
}

/**
 * The track shown in the detail panel: the happy path, then where the payment actually is.
 * Each step carries the time it was reached (from the event history) or null if it has not been.
 */
export function buildTrack(status, events) {
  const reached = new Map();
  for (const e of events) if (!reached.has(e.to)) reached.set(e.to, e.at); // first time only: later same-status events are notes
  const path = ['CREATED', 'AUTHORIZED', 'CAPTURED'];
  const steps = path.map((s) => ({ status: s, at: reached.get(s) ?? null, state: reached.has(s) ? 'done' : 'todo' }));
  if (status === 'FAILED' || status === 'REFUNDED') {
    steps.push({ status, at: reached.get(status) ?? null, state: 'end' });
  }
  const current = steps.findLast((s) => s.state === 'done' || s.state === 'end');
  if (current && !(status === 'FAILED' || status === 'REFUNDED')) current.state = 'current';
  return steps;
}

export const PAYOUT_LABEL = {
  PENDING: 'Being prepared', BOOKED: 'Being prepared', SENT: 'Sent to your bank', SETTLED: 'Paid', FAILED: 'Failed'
};

/** The colour class of a payout status, reusing the payment status dots. */
export function payoutTone(status) {
  switch (status) {
    case 'SETTLED': return 's-captured';
    case 'SENT': return 's-authorized';
    case 'FAILED': return 's-failed';
    default: return 's-created';
  }
}

/** One plain sentence under the balance, so a merchant knows when money will move. */
export function balanceNote(summary) {
  if (summary.payableBalance === null || summary.payableBalance === undefined) {
    return 'The balance is not available right now. Your payouts below are up to date.';
  }
  if (summary.payableBalance <= 0) return 'Nothing is waiting to be paid out.';
  if (summary.payableBalance < summary.minimumPayout) {
    return `Balances under ${formatMoney(summary.minimumPayout, summary.currency)} wait until they grow. Yours will be included in a later payout.`;
  }
  return 'This is included in your next daily payout.';
}

export const DISPUTE_LABEL = {
  NEEDS_RESPONSE: 'Needs your response', UNDER_REVIEW: 'Under review', WON: 'You won', LOST: 'You lost'
};

export const DISPUTE_REASON = {
  FRAUDULENT: 'The customer says they did not make this payment',
  PRODUCT_NOT_RECEIVED: 'The customer says the product did not arrive',
  DUPLICATE: 'The customer says they were charged twice',
  OTHER: 'Another reason'
};

export function disputeTone(status) {
  switch (status) {
    case 'WON': return 's-captured';
    case 'LOST': return 's-failed';
    case 'NEEDS_RESPONSE': return 's-authorized';
    default: return 's-created';
  }
}

/** Money on hold: the sum of the open disputes, one entry per currency. */
export function heldTotals(disputes) {
  const totals = new Map();
  for (const d of disputes) {
    if (d.status === 'NEEDS_RESPONSE' || d.status === 'UNDER_REVIEW') {
      totals.set(d.currency, (totals.get(d.currency) ?? 0) + d.amount);
    }
  }
  return [...totals].map(([currency, amount]) => ({ currency, amount }));
}

/** One plain sentence on what happened to the money. */
export function disputeNote(d) {
  const money = formatMoney(d.amount, d.currency);
  switch (d.status) {
    case 'WON': return `${money} was returned to your balance.`;
    case 'LOST': return `${money} went back to the customer.`;
    default: return `${money} is on hold until this is decided.`;
  }
}

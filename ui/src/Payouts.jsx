import React, { useCallback, useEffect, useState } from 'react';
import { api } from './api.js';
import { PAYOUT_LABEL, balanceNote, formatMoney, payoutTone } from './format.js';

const FILTERS = [['', 'All'], ['SENT', 'On its way'], ['SETTLED', 'Paid'], ['FAILED', 'Failed']];

function dayLabel(isoDate) {
  return new Intl.DateTimeFormat('en-GB', { day: '2-digit', month: 'short', year: 'numeric' }).format(new Date(isoDate));
}

export default function Payouts({ onAuthLost }) {
  const [summary, setSummary] = useState(null);
  const [rows, setRows] = useState(null);
  const [filter, setFilter] = useState('');
  const [error, setError] = useState('');

  const load = useCallback(async () => {
    try {
      const [s, p] = await Promise.all([api.payoutSummary(), api.payouts(filter)]);
      setSummary(s); setRows(p); setError('');
    } catch (e) { if (e.status === 401) onAuthLost(); else setError(e.message); }
  }, [filter, onAuthLost]);

  useEffect(() => { load(); }, [load]);

  const c = summary?.currency ?? 'INR';

  return (
    <section>
      <header className="page-head"><h1>Payouts</h1></header>
      {error && <p className="error banner" role="alert">{error}</p>}

      {summary && (
        <>
          <div className="figures">
            <div>
              <span className="fig-label">Owed to you now</span>
              <b data-testid="owed">{summary.payableBalance == null ? 'Not available' : formatMoney(summary.payableBalance, c)}</b>
            </div>
            <div>
              <span className="fig-label">On its way to your bank</span>
              <b data-testid="in-transit">{formatMoney(summary.inTransit, c)}</b>
            </div>
            <div>
              <span className="fig-label">Paid to your bank</span>
              <b data-testid="paid-out">{formatMoney(summary.paidOut, c)}</b>
            </div>
          </div>
          <p className="hint">{balanceNote(summary)}</p>
        </>
      )}

      <h2 className="sub">Payout history</h2>
      <div className="tabs" role="tablist" aria-label="Filter payouts">
        {FILTERS.map(([v, l]) => (
          <button key={v} role="tab" aria-selected={filter === v} className={filter === v ? 'tab on' : 'tab'} onClick={() => setFilter(v)}>{l}</button>
        ))}
      </div>
      <div className="ledger">
        {rows && rows.length === 0 && <p className="empty">No payouts yet. Captured payments are paid out once a day.</p>}
        {rows && rows.map((p) => (
          <div className="row wh payout" key={p.id}>
            <span className="what">
              <span>{dayLabel(p.settlementDate)}</span>
              {p.failureReason && <code>{p.failureReason}</code>}
            </span>
            <span className={`status ${payoutTone(p.status)}`}><i aria-hidden="true" />{PAYOUT_LABEL[p.status] ?? p.status}</span>
            <span className="num">{formatMoney(p.amount, p.currency)}</span>
          </div>
        ))}
      </div>
    </section>
  );
}

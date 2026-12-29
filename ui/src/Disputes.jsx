import React, { Fragment, useCallback, useEffect, useState } from 'react';
import { api } from './api.js';
import { DISPUTE_LABEL, DISPUTE_REASON, disputeNote, disputeTone, formatMoney, heldTotals, shortId } from './format.js';

const FILTERS = [['', 'All'], ['NEEDS_RESPONSE', 'Needs response'], ['UNDER_REVIEW', 'Under review'], ['WON', 'Won'], ['LOST', 'Lost']];

function dayLabel(iso) {
  return new Intl.DateTimeFormat('en-GB', { day: '2-digit', month: 'short', year: 'numeric' }).format(new Date(iso));
}

export default function Disputes({ onAuthLost }) {
  const [rows, setRows] = useState(null);
  const [filter, setFilter] = useState('');
  const [answering, setAnswering] = useState(null);
  const [text, setText] = useState('');
  const [error, setError] = useState('');
  const [formError, setFormError] = useState('');

  const handle = useCallback((e, setter) => { if (e.status === 401) onAuthLost(); else setter(e.message); }, [onAuthLost]);

  const load = useCallback(async () => {
    try { setRows(await api.disputes()); setError(''); } catch (e) { handle(e, setError); }
  }, [handle]);

  useEffect(() => { load(); }, [load]);

  async function send(e) {
    e.preventDefault(); setFormError('');
    try {
      await api.sendEvidence(answering, text.trim());
      setAnswering(null); setText(''); load();
    } catch (err) { handle(err, setFormError); }
  }

  const held = rows ? heldTotals(rows) : [];
  const shown = rows ? rows.filter((d) => !filter || d.status === filter) : null;

  return (
    <section>
      <header className="page-head"><h1>Disputes</h1></header>
      {error && <p className="error banner" role="alert">{error}</p>}
      <p className="hint lead">
        A dispute is a customer's bank asking for money back. While it is open, that amount is held and is not paid out to you.
        If you win, it returns to your balance.
      </p>

      {rows && (
        <div className="figures one">
          <div>
            <span className="fig-label">On hold because of open disputes</span>
            <b data-testid="held">{held.length === 0 ? formatMoney(0, 'INR') : held.map((h) => formatMoney(h.amount, h.currency)).join('  ')}</b>
          </div>
        </div>
      )}

      <div className="tabs" role="tablist" aria-label="Filter disputes">
        {FILTERS.map(([v, l]) => (
          <button key={v} role="tab" aria-selected={filter === v} className={filter === v ? 'tab on' : 'tab'} onClick={() => setFilter(v)}>{l}</button>
        ))}
      </div>
      <div className="ledger">
        {shown && shown.length === 0 && <p className="empty">No disputes here. That is good news.</p>}
        {shown && shown.map((d) => (
          <Fragment key={d.id}>
            <div className="row wh dispute">
              <span className="what">
                <span>{DISPUTE_REASON[d.reason] ?? d.reason}</span>
                <small>{dayLabel(d.openedAt)} · payment {shortId(d.paymentId)} · {disputeNote(d)}</small>
              </span>
              <span className={`status ${disputeTone(d.status)}`}><i aria-hidden="true" />{DISPUTE_LABEL[d.status] ?? d.status}</span>
              <span className="num">{formatMoney(d.amount, d.currency)}</span>
            </div>
            {d.evidence && <p className="evidence"><b>Your response</b>{d.evidence}</p>}
            {d.status === 'NEEDS_RESPONSE' && answering !== d.id && (
              <p className="respond-open"><button className="small" onClick={() => { setAnswering(d.id); setText(''); setFormError(''); }}>Respond to this dispute</button></p>
            )}
            {answering === d.id && (
              <form className="respond" onSubmit={send}>
                <label htmlFor={`ev-${d.id}`}>What happened? Include delivery details, tracking numbers and anything the customer agreed to.</label>
                <textarea id={`ev-${d.id}`} rows={4} maxLength={2000} value={text} onChange={(e) => setText(e.target.value)} required />
                {formError && <p className="error" role="alert">{formError}</p>}
                <div>
                  <button className="primary" type="submit" disabled={!text.trim()}>Send response</button>
                  <button type="button" className="small" onClick={() => setAnswering(null)}>Cancel</button>
                </div>
                <p className="hint">You can send a response once. It cannot be changed afterwards.</p>
              </form>
            )}
          </Fragment>
        ))}
      </div>
    </section>
  );
}

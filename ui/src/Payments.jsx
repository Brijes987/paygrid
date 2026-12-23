import React, { useCallback, useEffect, useRef, useState } from 'react';
import { api } from './api.js';
import { STATUSES, STATUS_LABEL, formatMoney, formatTime, pageLabel, shortId } from './format.js';
import NewPayment from './NewPayment.jsx';
import PaymentPanel from './PaymentPanel.jsx';

const SIZE = 20;

export function StatusMark({ status }) {
  return <span className={`status s-${status.toLowerCase()}`}><i aria-hidden="true" />{STATUS_LABEL[status]}</span>;
}

export default function Payments({ onAuthLost }) {
  const [status, setStatus] = useState('');
  const [page, setPage] = useState(0);
  const [data, setData] = useState(null);
  const [counts, setCounts] = useState(null);
  const [error, setError] = useState('');
  const [openId, setOpenId] = useState(null);
  const [creating, setCreating] = useState(false);
  const seq = useRef(0);

  const load = useCallback(async () => {
    const mine = ++seq.current;
    try {
      const [list, c] = await Promise.all([api.listPayments({ status, page, size: SIZE }), api.countByStatus(STATUSES)]);
      if (mine !== seq.current) return;           // a newer request is in flight; ignore this late answer
      setData(list); setCounts(c); setError('');
    } catch (e) {
      if (mine !== seq.current) return;
      if (e.status === 401) onAuthLost(); else setError(e.message);
    }
  }, [status, page, onAuthLost]);

  useEffect(() => { load(); }, [load]);

  const total = counts ? Object.values(counts).reduce((a, b) => a + b, 0) : null;
  const pick = (s) => { setStatus(s); setPage(0); setData(null); };

  return (
    <section>
      <header className="page-head">
        <h1>Payments</h1>
        <button className="primary" onClick={() => setCreating(true)}>New payment</button>
      </header>

      <div className="tabs" role="tablist" aria-label="Filter by status">
        <button role="tab" aria-selected={status === ''} className={status === '' ? 'tab on' : 'tab'} onClick={() => pick('')}>
          All <b>{total ?? '–'}</b>
        </button>
        {STATUSES.map((s) => (
          <button key={s} role="tab" aria-selected={status === s} className={status === s ? 'tab on' : 'tab'} onClick={() => pick(s)}>
            {STATUS_LABEL[s]} <b>{counts ? counts[s] : '–'}</b>
          </button>
        ))}
      </div>

      {error && <p className="error banner" role="alert">{error} <button className="link" onClick={load}>Try again</button></p>}

      <div className="ledger" aria-busy={!data}>
        <div className="row head" role="row">
          <span>Created</span><span>Payment</span><span>Status</span><span className="num">Amount</span>
        </div>
        {!data && !error && <p className="empty">Loading payments…</p>}
        {data && data.items.length === 0 && (
          <p className="empty">
            {status ? `No ${STATUS_LABEL[status].toLowerCase()} payments.` : 'No payments yet.'}{' '}
            {!status && <button className="link" onClick={() => setCreating(true)}>Create your first payment</button>}
          </p>
        )}
        {data && data.items.map((p) => (
          <button key={p.id} className={`row item${p.id === openId ? ' open' : ''}`} onClick={() => setOpenId(p.id)}>
            <span className="when">{formatTime(p.createdAt)}</span>
            <span className="what"><span>{p.description || 'No description'}</span><code>{shortId(p.id)}</code></span>
            <StatusMark status={p.status} />
            <span className="num">{formatMoney(p.amount, p.currency)}</span>
          </button>
        ))}
      </div>

      {data && data.total > 0 && (
        <footer className="pager">
          <span>{pageLabel(data.page, data.size, data.total)}</span>
          <button disabled={page === 0} onClick={() => setPage(page - 1)}>Previous</button>
          <button disabled={(page + 1) * SIZE >= data.total} onClick={() => setPage(page + 1)}>Next</button>
        </footer>
      )}

      {creating && <NewPayment onClose={() => setCreating(false)}
                               onCreated={(p) => { setCreating(false); setStatus(''); setPage(0); setOpenId(p.id); load(); }} />}
      {openId && <PaymentPanel id={openId} onClose={() => setOpenId(null)} onChanged={load} onAuthLost={onAuthLost} />}
    </section>
  );
}

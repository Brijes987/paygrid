import React, { useCallback, useEffect, useState } from 'react';
import { api } from './api.js';
import { STATUS_LABEL, buildTrack, formatMoney, formatTime, nextActions } from './format.js';
import { StatusMark } from './Payments.jsx';

const isLedgerNote = (e) => e.from === e.to && e.reason?.startsWith('ledger posted');

export default function PaymentPanel({ id, onClose, onChanged, onAuthLost }) {
  const [payment, setPayment] = useState(null);
  const [events, setEvents] = useState([]);
  const [risk, setRisk] = useState(null);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const [failing, setFailing] = useState(false);
  const [reason, setReason] = useState('');

  const load = useCallback(async () => {
    try {
      const [p, ev, rk] = await Promise.all([api.getPayment(id), api.events(id), api.risk(id)]);
      setPayment(p); setEvents(ev); setRisk(rk);
    } catch (e) {
      if (e.status === 401) onAuthLost(); else setError(e.message);
    }
  }, [id, onAuthLost]);

  useEffect(() => { setPayment(null); setError(''); setFailing(false); load(); }, [load]);

  // The ledger entry arrives asynchronously after a capture (outbox -> Kafka -> ledger). Check a few times.
  const waitingForLedger = payment?.status === 'CAPTURED' && !events.some(isLedgerNote);
  useEffect(() => {
    if (!waitingForLedger) return undefined;
    const t = setInterval(load, 3000);
    return () => clearInterval(t);
  }, [waitingForLedger, load]);

  useEffect(() => {
    const onKey = (e) => e.key === 'Escape' && onClose();
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [onClose]);

  async function act(action) {
    setBusy(true); setError('');
    try {
      await api.act(id, action, reason.trim());
      setFailing(false); setReason('');
      await load(); onChanged();
    } catch (e) {
      if (e.status === 401) onAuthLost();
      else {
        setError(e.code === 'INVALID_TRANSITION' || e.code === 'CONCURRENT_UPDATE'
          ? `${e.message} The payment may have changed; it has been reloaded.` : e.message);
        load();
      }
    } finally { setBusy(false); }
  }

  const history = events.filter((e) => !isLedgerNote(e));
  const track = payment ? buildTrack(payment.status, events.length ? events : [{ to: 'CREATED', at: payment.createdAt }]) : [];
  const actions = payment ? nextActions(payment.status) : [];

  return (
    <aside className="panel" aria-label="Payment details">
      <button className="close" onClick={onClose} aria-label="Close details">Close</button>
      {!payment && !error && <p className="empty">Loading…</p>}
      {error && <p className="error" role="alert">{error}</p>}
      {payment && (
        <>
          <div className="p-amount">{formatMoney(payment.amount, payment.currency)}</div>
          <div className="p-meta"><StatusMark status={payment.status} /><span>{payment.description || 'No description'}</span></div>
          <code className="p-id">{payment.id}</code>

          <ol className="track" aria-label="Progress">
            {track.map((s) => (
              <li key={s.status} className={`t-${s.state} ts-${s.status.toLowerCase()}`}>
                <span className="dot" aria-hidden="true" />
                <span className="t-name">{STATUS_LABEL[s.status]}</span>
                <span className="t-at">{s.at ? formatTime(s.at) : ''}</span>
              </li>
            ))}
          </ol>

          {payment.failureReason && <p className="reason">Failed: {payment.failureReason}</p>}

          {actions.length > 0 && !failing && (
            <div className="actions left">
              {actions.map((a) => (
                <button key={a.to} className={a.danger ? 'danger' : 'primary'} disabled={busy}
                        onClick={() => (a.to === 'fail' ? setFailing(true) : act(a.to))}>{a.label}</button>
              ))}
            </div>
          )}
          {failing && (
            <form className="fail-form" onSubmit={(e) => { e.preventDefault(); act('fail'); }}>
              <label htmlFor="reason">Why did it fail?</label>
              <input id="reason" autoFocus value={reason} onChange={(e) => setReason(e.target.value)} placeholder="card declined" />
              <div className="actions left">
                <button type="button" onClick={() => setFailing(false)}>Back</button>
                <button className="danger" disabled={busy || !reason.trim()}>Mark as failed</button>
              </div>
            </form>
          )}

          <h3>Ledger</h3>
          <p className="ledger-line">
            {events.some(isLedgerNote) ? 'Booked in the ledger.'
              : payment.status === 'CAPTURED' ? 'Waiting for the ledger to book this payment…'
              : 'Nothing booked yet. The ledger entry is created when the payment is captured.'}
          </p>

          <h3>Risk check</h3>
          {!risk ? <p className="ledger-line">Runs when the payment is authorized.</p> : (
            <div className="risk">
              <div className={`verdict v-${risk.decision.toLowerCase()}`}>
                <b>{risk.decision === 'ALLOW' ? 'Allowed' : risk.decision === 'REVIEW' ? 'Needs review' : 'Declined'}</b>
                <span>score {risk.score}</span>
              </div>
              {risk.hits.length === 0 ? <p className="ledger-line">No rules triggered.</p> : (
                <ul>{risk.hits.map((h) => <li key={h.code}><b>{h.code.replaceAll('_', ' ').toLowerCase()}</b> +{h.score}<br /><span>{h.detail}</span></li>)}</ul>
              )}
            </div>
          )}

          <h3>History</h3>
          <ul className="history">
            {[...history].reverse().map((e, i) => (
              <li key={i}>
                <span>{e.to ? STATUS_LABEL[e.to] : ''}{e.reason && e.reason !== 'payment created' ? ` · ${e.reason}` : ''}</span>
                <time>{formatTime(e.at)}</time>
              </li>
            ))}
          </ul>
        </>
      )}
    </aside>
  );
}

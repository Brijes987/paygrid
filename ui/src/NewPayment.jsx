import React, { useEffect, useRef, useState } from 'react';
import { api } from './api.js';
import { toMinorUnits } from './format.js';

export default function NewPayment({ onClose, onCreated }) {
  const [amount, setAmount] = useState('');
  const [currency, setCurrency] = useState('INR');
  const [description, setDescription] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  // One key per opened form: if the request is retried (double click, flaky network) the server replays
  // the first result instead of creating a second payment.
  const idempotencyKey = useRef(crypto.randomUUID());
  const first = useRef(null);

  useEffect(() => { first.current?.focus(); }, []);

  async function submit(e) {
    e.preventDefault();
    const minor = toMinorUnits(amount);
    if (minor === null) { setError('Enter an amount greater than zero with at most two decimals, for example 499.00.'); return; }
    setBusy(true); setError('');
    try {
      onCreated(await api.createPayment({ amount: minor, currency, description: description.trim() || undefined }, idempotencyKey.current));
    } catch (err) {
      setError(err.message); setBusy(false);
    }
  }

  return (
    <div className="scrim" onMouseDown={(e) => e.target === e.currentTarget && onClose()} onKeyDown={(e) => e.key === 'Escape' && onClose()}>
      <form className="dialog" onSubmit={submit} role="dialog" aria-modal="true" aria-labelledby="np-title">
        <h2 id="np-title">New payment</h2>
        <div className="pair">
          <div>
            <label htmlFor="amount">Amount</label>
            <input id="amount" ref={first} inputMode="decimal" className="num-in" value={amount}
                   onChange={(e) => setAmount(e.target.value)} placeholder="499.00" />
          </div>
          <div>
            <label htmlFor="currency">Currency</label>
            <select id="currency" value={currency} onChange={(e) => setCurrency(e.target.value)}>
              <option>INR</option><option>USD</option><option>EUR</option>
            </select>
          </div>
        </div>
        <label htmlFor="desc">Description <span className="opt">optional</span></label>
        <input id="desc" maxLength={255} value={description} onChange={(e) => setDescription(e.target.value)} />
        {error && <p className="error" role="alert">{error}</p>}
        <div className="actions">
          <button type="button" onClick={onClose}>Cancel</button>
          <button className="primary" disabled={busy}>{busy ? 'Creating…' : 'Create payment'}</button>
        </div>
      </form>
    </div>
  );
}

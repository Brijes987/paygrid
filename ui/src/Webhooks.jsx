import React, { useCallback, useEffect, useState } from 'react';
import { api } from './api.js';
import { formatTime, shortId } from './format.js';

const DELIVERY_LABEL = { PENDING: 'Waiting to retry', DELIVERED: 'Delivered', FAILED: 'Failed' };

export default function Webhooks({ onAuthLost }) {
  const [endpoints, setEndpoints] = useState(null);
  const [deliveries, setDeliveries] = useState(null);
  const [filter, setFilter] = useState('');
  const [url, setUrl] = useState('');
  const [secret, setSecret] = useState(null);
  const [error, setError] = useState('');
  const [formError, setFormError] = useState('');

  const handle = useCallback((e, setter) => { if (e.status === 401) onAuthLost(); else setter(e.message); }, [onAuthLost]);

  const load = useCallback(async () => {
    try {
      const [e, d] = await Promise.all([api.endpoints(), api.deliveries(filter)]);
      setEndpoints(e); setDeliveries(d); setError('');
    } catch (e) { handle(e, setError); }
  }, [filter, handle]);

  useEffect(() => { load(); }, [load]);

  async function add(e) {
    e.preventDefault(); setFormError('');
    try {
      const created = await api.createEndpoint(url.trim());
      setSecret(created); setUrl(''); load();
    } catch (err) { handle(err, setFormError); }
  }

  async function remove(id) {
    try { await api.deactivateEndpoint(id); load(); } catch (err) { handle(err, setError); }
  }

  async function redeliver(id) {
    try { await api.redeliver(id); load(); } catch (err) { handle(err, setError); }
  }

  return (
    <section>
      <header className="page-head"><h1>Webhooks</h1></header>
      {error && <p className="error banner" role="alert">{error}</p>}

      <h2 className="sub">Endpoints</h2>
      <form className="inline-form" onSubmit={add}>
        <label htmlFor="wh-url" className="sr">Endpoint URL</label>
        <input id="wh-url" value={url} onChange={(e) => setUrl(e.target.value)} placeholder="https://example.com/hooks/paygrid" required />
        <button className="primary" disabled={!url.trim()}>Add endpoint</button>
      </form>
      {formError && <p className="error" role="alert">{formError}</p>}
      {secret && (
        <div className="secret-box" role="status">
          <p>Signing secret for <b>{secret.url}</b>. Copy it now, it is not shown again. Use it to check the signature on each delivery.</p>
          <code className="secret" data-testid="wh-secret">{secret.secret}</code>
          <button onClick={() => setSecret(null)}>I have saved it</button>
        </div>
      )}
      <div className="ledger">
        {endpoints && endpoints.length === 0 && <p className="empty">No endpoints yet. Add an https URL to receive payment events.</p>}
        {endpoints && endpoints.map((e) => (
          <div className="row wh" key={e.id}>
            <span className="what"><span>{e.url}</span><code>{shortId(e.id)}</code></span>
            <span className={`status ${e.active ? 's-captured' : 's-refunded'}`}><i aria-hidden="true" />{e.active ? 'Active' : 'Turned off'}</span>
            <span>{e.active && <button className="danger small" onClick={() => remove(e.id)}>Turn off</button>}</span>
          </div>
        ))}
      </div>

      <h2 className="sub">Deliveries</h2>
      <div className="tabs" role="tablist" aria-label="Filter deliveries">
        {[['', 'All'], ['DELIVERED', 'Delivered'], ['PENDING', 'Waiting to retry'], ['FAILED', 'Failed']].map(([v, l]) => (
          <button key={v} role="tab" aria-selected={filter === v} className={filter === v ? 'tab on' : 'tab'} onClick={() => setFilter(v)}>{l}</button>
        ))}
      </div>
      <div className="ledger">
        {deliveries && deliveries.length === 0 && <p className="empty">No deliveries to show.</p>}
        {deliveries && deliveries.map((d) => (
          <div className="row wh" key={d.id}>
            <span className="what"><span>{d.eventType}</span>
              <code>{d.lastError ?? `sent ${formatTime(d.deliveredAt ?? d.createdAt)}`}</code></span>
            <span className={`status ${d.status === 'DELIVERED' ? 's-captured' : d.status === 'FAILED' ? 's-failed' : 's-authorized'}`}>
              <i aria-hidden="true" />{DELIVERY_LABEL[d.status]}{d.attempts > 1 ? ` (${d.attempts} tries)` : ''}
            </span>
            <span>{d.status === 'FAILED' && <button className="small" onClick={() => redeliver(d.id)}>Send again</button>}</span>
          </div>
        ))}
      </div>
    </section>
  );
}

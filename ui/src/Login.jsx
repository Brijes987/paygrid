import React, { useState } from 'react';
import { api, session } from './api.js';

export default function Login({ onDone }) {
  const [mode, setMode] = useState('key');
  return (
    <div className="login">
      <div className="login-card">
        <div className="brand dark"><span className="brand-mark" aria-hidden="true" />PayGrid</div>
        <h1>{mode === 'key' ? 'Sign in with your API key' : 'Create a merchant account'}</h1>
        {mode === 'key' ? <KeyForm onDone={onDone} /> : <RegisterForm onDone={onDone} />}
        <button className="link" onClick={() => setMode(mode === 'key' ? 'register' : 'key')}>
          {mode === 'key' ? 'No account yet? Create one' : 'Already have a key? Sign in'}
        </button>
      </div>
    </div>
  );
}

function KeyForm({ onDone }) {
  const [key, setKey] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);

  async function submit(e) {
    e.preventDefault();
    setBusy(true); setError('');
    try {
      await api.checkKey(key.trim());
      session.set(key.trim());
      onDone();
    } catch (err) {
      setError(err.message);
    } finally { setBusy(false); }
  }

  return (
    <form onSubmit={submit}>
      <label htmlFor="key">API key</label>
      <input id="key" className="mono" type="password" autoComplete="off" spellCheck="false"
             value={key} onChange={(e) => setKey(e.target.value)} placeholder="pg_live_…" required />
      <p className="hint">The key stays in this browser tab only and is forgotten when you close it.</p>
      {error && <p className="error" role="alert">{error}</p>}
      <button className="primary" disabled={busy || !key.trim()}>{busy ? 'Checking…' : 'Sign in'}</button>
    </form>
  );
}

function RegisterForm({ onDone }) {
  const [name, setName] = useState('');
  const [email, setEmail] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const [created, setCreated] = useState(null);

  async function submit(e) {
    e.preventDefault();
    setBusy(true); setError('');
    try {
      setCreated(await api.register(name.trim(), email.trim()));
    } catch (err) {
      setError(err.code === 'EMAIL_TAKEN' ? 'That email is already registered. Sign in with your existing key.' : err.message);
    } finally { setBusy(false); }
  }

  if (created) {
    return (
      <div>
        <p>Account created for <strong>{created.merchant.name}</strong>. Copy your API key now. It is shown only once.</p>
        <code className="secret" data-testid="new-key">{created.apiKey}</code>
        <button className="primary" onClick={() => { session.set(created.apiKey); onDone(); }}>
          I have saved it, continue
        </button>
      </div>
    );
  }

  return (
    <form onSubmit={submit}>
      <label htmlFor="name">Business name</label>
      <input id="name" value={name} onChange={(e) => setName(e.target.value)} required />
      <label htmlFor="email">Email</label>
      <input id="email" type="email" value={email} onChange={(e) => setEmail(e.target.value)} required />
      {error && <p className="error" role="alert">{error}</p>}
      <button className="primary" disabled={busy}>{busy ? 'Creating…' : 'Create account'}</button>
    </form>
  );
}

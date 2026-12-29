import React, { useState } from 'react';
import { api } from './api.js';

export default function Login({ onDone }) {
  const [mode, setMode] = useState('signin');
  return (
    <div className="login">
      <div className="login-card">
        <div className="brand dark"><span className="brand-mark" aria-hidden="true" />PayGrid</div>
        <h1>{mode === 'signin' ? 'Sign in' : 'Create a merchant account'}</h1>
        {mode === 'signin' ? <SignInForm onDone={onDone} /> : <SignUpForm onDone={onDone} />}
        <button className="link" onClick={() => setMode(mode === 'signin' ? 'signup' : 'signin')}>
          {mode === 'signin' ? 'No account yet? Create one' : 'Already have an account? Sign in'}
        </button>
      </div>
    </div>
  );
}

function SignInForm({ onDone }) {
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);

  async function submit(e) {
    e.preventDefault();
    setBusy(true); setError('');
    try {
      await api.login(email.trim(), password);
      onDone();
    } catch (err) {
      setError(err.message);
    } finally { setBusy(false); }
  }

  return (
    <form onSubmit={submit}>
      <label htmlFor="email">Email</label>
      <input id="email" type="email" autoComplete="username" value={email} onChange={(e) => setEmail(e.target.value)} required />
      <label htmlFor="password">Password</label>
      <input id="password" type="password" autoComplete="current-password" value={password} onChange={(e) => setPassword(e.target.value)} required />
      {error && <p className="error" role="alert">{error}</p>}
      <button className="primary" disabled={busy || !email.trim() || !password}>{busy ? 'Signing in…' : 'Sign in'}</button>
    </form>
  );
}

function SignUpForm({ onDone }) {
  const [name, setName] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const [created, setCreated] = useState(null);

  async function submit(e) {
    e.preventDefault();
    setBusy(true); setError('');
    try {
      const made = await api.signUp(name.trim(), email.trim(), password);
      await api.login(email.trim(), password);   // signed in, but show the API key before moving on: it is shown only once
      setCreated(made);
    } catch (err) {
      setError(err.code === 'EMAIL_TAKEN' ? 'That email is already registered. Sign in instead.' : err.message);
    } finally { setBusy(false); }
  }

  if (created) {
    return (
      <div>
        <p>Account created for <strong>{created.merchant.name}</strong>. This is your API key for calling PayGrid from your own servers. Copy it now. It is shown only once.</p>
        <code className="secret" data-testid="new-key">{created.apiKey}</code>
        <button className="primary" onClick={onDone}>I have saved it, continue</button>
      </div>
    );
  }

  return (
    <form onSubmit={submit}>
      <label htmlFor="name">Business name</label>
      <input id="name" value={name} onChange={(e) => setName(e.target.value)} required />
      <label htmlFor="email">Email</label>
      <input id="email" type="email" autoComplete="username" value={email} onChange={(e) => setEmail(e.target.value)} required />
      <label htmlFor="password">Password</label>
      <input id="password" type="password" autoComplete="new-password" minLength={10} maxLength={128}
             value={password} onChange={(e) => setPassword(e.target.value)} required />
      <p className="hint">At least 10 characters. A few random words work well.</p>
      {error && <p className="error" role="alert">{error}</p>}
      <button className="primary" disabled={busy || password.length < 10}>{busy ? 'Creating…' : 'Create account'}</button>
    </form>
  );
}

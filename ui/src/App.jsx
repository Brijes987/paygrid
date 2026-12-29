import React, { useCallback, useEffect, useState } from 'react';
import { api } from './api.js';
import Login from './Login.jsx';
import Payments from './Payments.jsx';
import Webhooks from './Webhooks.jsx';
import Payouts from './Payouts.jsx';
import Disputes from './Disputes.jsx';

export default function App() {
  const [signedIn, setSignedIn] = useState(null);   // null while we ask the server whether the cookie is still good
  const [view, setView] = useState('payments');

  useEffect(() => { api.me().then(() => setSignedIn(true), () => setSignedIn(false)); }, []);

  const signOut = useCallback(() => {
    api.logout().catch(() => {}).finally(() => { setView('payments'); setSignedIn(false); });
  }, []);

  if (signedIn === null) return <div className="login" aria-busy="true"><p className="hint">Loading…</p></div>;
  if (!signedIn) return <Login onDone={() => setSignedIn(true)} />;

  return (
    <div className="shell">
      <nav className="rail" aria-label="Main">
        <div className="brand"><span className="brand-mark" aria-hidden="true" />PayGrid</div>
        <button className={view === 'payments' ? 'nav on' : 'nav'} onClick={() => setView('payments')}>Payments</button>
        <button className={view === 'payouts' ? 'nav on' : 'nav'} onClick={() => setView('payouts')}>Payouts</button>
        <button className={view === 'disputes' ? 'nav on' : 'nav'} onClick={() => setView('disputes')}>Disputes</button>
        <button className={view === 'webhooks' ? 'nav on' : 'nav'} onClick={() => setView('webhooks')}>Webhooks</button>
        <button className="nav out" onClick={signOut}>Sign out</button>
      </nav>
      <main className="main">
        {view === 'payments' && <Payments onAuthLost={signOut} />}
        {view === 'payouts' && <Payouts onAuthLost={signOut} />}
        {view === 'disputes' && <Disputes onAuthLost={signOut} />}
        {view === 'webhooks' && <Webhooks onAuthLost={signOut} />}
      </main>
    </div>
  );
}

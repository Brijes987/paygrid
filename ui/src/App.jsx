import React, { useCallback, useState } from 'react';
import { session } from './api.js';
import Login from './Login.jsx';
import Payments from './Payments.jsx';
import Webhooks from './Webhooks.jsx';
import Payouts from './Payouts.jsx';
import Disputes from './Disputes.jsx';

export default function App() {
  const [signedIn, setSignedIn] = useState(() => Boolean(session.get()));
  const [view, setView] = useState('payments');

  const signOut = useCallback(() => { session.clear(); setView('payments'); setSignedIn(false); }, []);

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

// A fake PayGrid gateway for working on the UI without the Java services.
//   npm run stub                      (port 8090)
//   set API_TARGET=http://localhost:8090 && npm run dev
// Sign in with the key  pg_live_demo
import http from 'node:http';
import { randomUUID } from 'node:crypto';

const PORT = Number(process.env.PORT || 8090);
const DEMO_EMAIL = 'demo@example.com';
const DEMO_PASSWORD = 'demo-password-123';
const sessions = new Set();
const accounts = new Map([[DEMO_EMAIL, DEMO_PASSWORD]]);
const cookieOf = (req) => (req.headers.cookie || '').split(';').map((c) => c.trim()).find((c) => c.startsWith('paygrid_session='))?.slice(16);
const merchantId = randomUUID();
const payments = [];
const events = new Map();
const risks = new Map();
const idem = new Map();
const endpoints = [];
const deliveries = [];

const iso = (ms) => new Date(ms).toISOString();
const note = (id, from, to, reason, at = Date.now()) => events.get(id).push({ from, to, reason, at: iso(at) });

function seed() {
  const now = Date.now();
  const statuses = ['CAPTURED', 'CAPTURED', 'CAPTURED', 'AUTHORIZED', 'CREATED', 'FAILED', 'REFUNDED'];
  const things = ['Annual plan', 'Order #1042', 'Workshop seat', 'Starter kit', 'Invoice 2026-11', 'Top-up', null];
  for (let i = 0; i < 47; i++) {
    const created = now - i * 3.1 * 3600_000;
    const status = statuses[i % statuses.length];
    const p = {
      id: randomUUID(), merchantId, amount: 4900 + ((i * 7919) % 250000), currency: ['INR', 'INR', 'USD', 'EUR'][i % 4],
      status, description: things[i % things.length], failureReason: status === 'FAILED' ? 'card declined by issuer' : null,
      createdAt: iso(created), updatedAt: iso(created + 60_000)
    };
    payments.push(p);
    events.set(p.id, []);
    note(p.id, null, 'CREATED', 'payment created', created);
    if (status !== 'CREATED' && status !== 'FAILED') {
      note(p.id, 'CREATED', 'AUTHORIZED', null, created + 20_000);
      risks.set(p.id, assess(p));
    }
    if (status === 'CAPTURED' || status === 'REFUNDED') {
      note(p.id, 'AUTHORIZED', 'CAPTURED', null, created + 50_000);
      note(p.id, 'CAPTURED', 'CAPTURED', `ledger posted: ${randomUUID()}`, created + 52_000);
    }
    if (status === 'REFUNDED') note(p.id, 'CAPTURED', 'REFUNDED', 'refund requested', created + 80_000);
    if (status === 'FAILED') note(p.id, 'CREATED', 'FAILED', p.failureReason, created + 30_000);
  }
  endpoints.push({ id: randomUUID(), url: 'https://shop.example.com/hooks/paygrid', active: true, createdAt: iso(now - 9 * 86400_000) });
  const e = endpoints[0].id;
  for (const [i, [type, status, code]] of [['payment.captured', 'DELIVERED', 200], ['payment.authorized', 'DELIVERED', 200],
    ['payment.captured', 'FAILED', 500], ['payment.refunded', 'PENDING', 503]].entries()) {
    deliveries.push({ id: randomUUID(), endpointId: e, eventId: randomUUID(), eventType: type, status, attempts: status === 'FAILED' ? 6 : 1,
      nextAttemptAt: status === 'PENDING' ? iso(now + 60_000) : null, lastStatusCode: code,
      lastError: status === 'DELIVERED' ? null : `HTTP ${code} from endpoint`, createdAt: iso(now - i * 1800_000),
      deliveredAt: status === 'DELIVERED' ? iso(now - i * 1800_000 + 900) : null });
  }
}

function assess(p) {
  const hits = [];
  let score = 0;
  if (p.amount > 150000) { hits.push({ code: 'HIGH_AMOUNT', score: 40, detail: 'amount above the review threshold' }); score += 40; }
  if (p.amount > 220000) { hits.push({ code: 'AMOUNT_SPIKE', score: 30, detail: 'more than 5x your recent average' }); score += 30; }
  return { score, decision: score >= 70 ? 'DECLINE' : score >= 40 ? 'REVIEW' : 'ALLOW', hits, assessedAt: iso(Date.now()) };
}

const day = (n) => new Date(Date.now() - n * 86400000).toISOString().slice(0, 10);
const payouts = [
  { id: randomUUID(), currency: 'INR', settlementDate: day(0), amount: 64000, status: 'SENT', failureReason: null, sentAt: iso(Date.now() - 3600000), settledAt: null },
  { id: randomUUID(), currency: 'INR', settlementDate: day(1), amount: 231500, status: 'SETTLED', failureReason: null, sentAt: iso(Date.now() - 90000000), settledAt: iso(Date.now() - 80000000) },
  { id: randomUUID(), currency: 'INR', settlementDate: day(2), amount: 280800, status: 'SETTLED', failureReason: null, sentAt: iso(Date.now() - 180000000), settledAt: iso(Date.now() - 170000000) },
  { id: randomUUID(), currency: 'INR', settlementDate: day(3), amount: 9900, status: 'FAILED', failureReason: 'ledger refused the payout: INSUFFICIENT_FUNDS', sentAt: null, settledAt: null }
];

const disputes = [
  { id: randomUUID(), paymentId: randomUUID(), currency: 'INR', amount: 30000, reason: 'PRODUCT_NOT_RECEIVED', status: 'NEEDS_RESPONSE', evidence: null, openedAt: iso(Date.now() - 86400000), evidenceAt: null, closedAt: null },
  { id: randomUUID(), paymentId: randomUUID(), currency: 'INR', amount: 12500, reason: 'FRAUDULENT', status: 'UNDER_REVIEW', evidence: 'Delivered on 3 Dec, signed for by the customer.', openedAt: iso(Date.now() - 4 * 86400000), evidenceAt: iso(Date.now() - 3 * 86400000), closedAt: null },
  { id: randomUUID(), paymentId: randomUUID(), currency: 'INR', amount: 99900, reason: 'DUPLICATE', status: 'WON', evidence: 'Two different orders, invoices attached.', openedAt: iso(Date.now() - 20 * 86400000), evidenceAt: iso(Date.now() - 19 * 86400000), closedAt: iso(Date.now() - 10 * 86400000) }
];

const ALLOWED = { CREATED: ['AUTHORIZED', 'FAILED'], AUTHORIZED: ['CAPTURED', 'FAILED'], CAPTURED: ['REFUNDED'], FAILED: [], REFUNDED: [] };

function send(res, status, body, headers = {}) {
  res.writeHead(status, { 'Content-Type': 'application/json', ...headers });
  res.end(body === undefined ? '' : JSON.stringify(body));
}
const err = (res, status, code, message) => send(res, status, { code, message, timestamp: iso(Date.now()) });

function readBody(req) {
  return new Promise((resolve) => {
    let s = '';
    req.on('data', (c) => (s += c));
    req.on('end', () => { try { resolve(s ? JSON.parse(s) : {}); } catch { resolve({}); } });
  });
}

const server = http.createServer(async (req, res) => {
  const url = new URL(req.url, 'http://x');
  const path = url.pathname;
  const delay = Number(process.env.DELAY_MS || 0);
  if (delay) await new Promise((r) => setTimeout(r, delay));

  const merchantView = (name, email) => ({ id: merchantId, name, email, apiKeyPrefix: 'pg_live_demo', status: 'ACTIVE', rateLimitPerSec: 50 });

  if (req.method === 'POST' && path === '/api/v1/merchants') {
    const b = await readBody(req);
    if (!b.name || !b.email) return err(res, 400, 'VALIDATION_FAILED', 'name and email are required');
    if (b.password && b.password.length < 10) return err(res, 400, 'VALIDATION_FAILED', 'password: size must be between 10 and 128');
    if (b.email === 'taken@example.com' || accounts.has(b.email.toLowerCase())) return err(res, 409, 'EMAIL_TAKEN', 'A merchant with this email already exists');
    if (b.password) accounts.set(b.email.toLowerCase(), b.password);
    const key = `pg_live_${randomUUID().replace(/-/g, '')}`;
    return send(res, 201, { merchant: { ...merchantView(b.name, b.email), apiKeyPrefix: key.slice(0, 12) }, apiKey: key });
  }
  if (req.method === 'POST' && path === '/api/v1/auth/login') {
    const b = await readBody(req);
    if (accounts.get(String(b.email || '').toLowerCase()) !== b.password) return err(res, 401, 'INVALID_CREDENTIALS', 'Wrong email or password');
    const token = randomUUID();
    sessions.add(token);
    return send(res, 200, merchantView('Demo Store', b.email), { 'Set-Cookie': `paygrid_session=${token}; HttpOnly; SameSite=Strict; Path=/` });
  }

  // everything below needs a signed-in session cookie, sent with the X-Requested-With header (the real gateway checks both)
  const session = cookieOf(req);
  if (!session) return err(res, 401, 'MISSING_API_KEY', 'Sign in to the dashboard');
  if (!sessions.has(session)) return err(res, 401, 'INVALID_SESSION', 'Sign in again');
  if (req.method !== 'GET' && req.headers['x-requested-with'] !== 'paygrid-dashboard') return err(res, 403, 'CSRF_CHECK_FAILED', 'Missing X-Requested-With header');
  if (req.method === 'POST' && path === '/api/v1/auth/logout') {
    sessions.delete(session);
    return send(res, 204, undefined, { 'Set-Cookie': 'paygrid_session=; Max-Age=0; Path=/' });
  }
  if (req.method === 'GET' && path === '/api/v1/auth/me') return send(res, 200, merchantView('Demo Store', DEMO_EMAIL));

  let m;
  if (req.method === 'GET' && path === '/api/v1/payments') {
    const status = url.searchParams.get('status');
    const page = Number(url.searchParams.get('page') || 0);
    const size = Math.min(100, Number(url.searchParams.get('size') || 20));
    const all = payments.filter((p) => !status || p.status === status).sort((a, b) => b.createdAt.localeCompare(a.createdAt));
    return send(res, 200, { items: all.slice(page * size, page * size + size), total: all.length, page, size });
  }
  if (req.method === 'POST' && path === '/api/v1/payments') {
    const b = await readBody(req);
    const ik = req.headers['idempotency-key'];
    if (!ik) return err(res, 400, 'MISSING_HEADER', "Required header 'Idempotency-Key' is missing");
    if (idem.has(ik)) return send(res, 200, idem.get(ik), { 'Idempotent-Replayed': 'true' });
    if (!(b.amount >= 1) || !['INR', 'USD', 'EUR'].includes(b.currency)) return err(res, 400, 'VALIDATION_FAILED', 'amount and currency are invalid');
    const now = Date.now();
    const p = { id: randomUUID(), merchantId, amount: b.amount, currency: b.currency, status: 'CREATED', description: b.description || null, failureReason: null, createdAt: iso(now), updatedAt: iso(now) };
    payments.push(p); events.set(p.id, []); note(p.id, null, 'CREATED', 'payment created');
    idem.set(ik, p);
    return send(res, 201, p);
  }
  if ((m = path.match(/^\/api\/v1\/payments\/([^/]+)(?:\/(events|risk|authorize|capture|fail|refund))?$/))) {
    const p = payments.find((x) => x.id === m[1]);
    if (!p) return err(res, 404, 'PAYMENT_NOT_FOUND', 'Payment not found');
    const sub = m[2];
    if (req.method === 'GET' && !sub) return send(res, 200, p);
    if (req.method === 'GET' && sub === 'events') return send(res, 200, events.get(p.id));
    if (req.method === 'GET' && sub === 'risk') return risks.has(p.id) ? send(res, 200, risks.get(p.id)) : err(res, 404, 'NOT_ASSESSED', 'Not assessed yet');
    if (req.method === 'POST' && sub) {
      const target = { authorize: 'AUTHORIZED', capture: 'CAPTURED', fail: 'FAILED', refund: 'REFUNDED' }[sub];
      if (!target) return err(res, 404, 'NOT_FOUND', 'Unknown action');
      if (!ALLOWED[p.status].includes(target)) return err(res, 409, 'INVALID_TRANSITION', `Cannot go from ${p.status} to ${target}`);
      const body = await readBody(req);
      const from = p.status;
      p.status = target; p.updatedAt = iso(Date.now());
      if (target === 'FAILED') p.failureReason = body.reason;
      note(p.id, from, target, target === 'FAILED' ? body.reason : sub === 'refund' ? 'refund requested' : null);
      if (target === 'AUTHORIZED') risks.set(p.id, assess(p));
      if (target === 'CAPTURED') setTimeout(() => note(p.id, 'CAPTURED', 'CAPTURED', `ledger posted: ${randomUUID()}`), 1200);
      return send(res, 200, p);
    }
  }
  if (req.method === 'GET' && path === '/api/v1/webhooks/endpoints') return send(res, 200, endpoints);
  if (req.method === 'POST' && path === '/api/v1/webhooks/endpoints') {
    const b = await readBody(req);
    if (!/^https:\/\//.test(b.url || '')) return err(res, 400, 'INVALID_WEBHOOK_URL', 'Webhook URLs must use https');
    const e = { id: randomUUID(), url: b.url, active: true, secret: `whsec_${randomUUID().replace(/-/g, '')}`, createdAt: iso(Date.now()) };
    endpoints.push({ id: e.id, url: e.url, active: true, createdAt: e.createdAt });
    return send(res, 201, e);
  }
  if (req.method === 'DELETE' && (m = path.match(/^\/api\/v1\/webhooks\/endpoints\/([^/]+)$/))) {
    const e = endpoints.find((x) => x.id === m[1]);
    if (!e) return err(res, 404, 'NOT_FOUND', 'Endpoint not found');
    e.active = false;
    return send(res, 200, e);
  }
  if (req.method === 'GET' && path === '/api/v1/webhooks/deliveries') {
    const status = url.searchParams.get('status');
    return send(res, 200, deliveries.filter((d) => !status || d.status === status));
  }
  if (req.method === 'POST' && (m = path.match(/^\/api\/v1\/webhooks\/deliveries\/([^/]+)\/redeliver$/))) {
    const d = deliveries.find((x) => x.id === m[1]);
    if (!d) return err(res, 404, 'NOT_FOUND', 'Delivery not found');
    d.status = 'PENDING'; d.nextAttemptAt = iso(Date.now() + 5000);
    return send(res, 200, d);
  }
  if (req.method === 'GET' && path === '/api/v1/disputes') {
    return send(res, 200, disputes);
  }
  if (req.method === 'POST' && (m = path.match(/^\/api\/v1\/disputes\/([^/]+)\/evidence$/))) {
    const d = disputes.find((x) => x.id === m[1]);
    if (!d) return err(res, 404, 'NOT_FOUND', 'Dispute not found');
    if (d.status !== 'NEEDS_RESPONSE') return err(res, 409, 'EVIDENCE_ALREADY_SUBMITTED', 'Evidence was already sent for this dispute');
    return readBody(req).then((b) => { d.evidence = b.text; d.status = 'UNDER_REVIEW'; d.evidenceAt = iso(Date.now()); send(res, 200, d); });
  }
  if (req.method === 'GET' && path === '/api/v1/payouts/summary') {
    return send(res, 200, { currency: 'INR', payableBalance: 184250, inTransit: 64000, paidOut: 512300, minimumPayout: 100 });
  }
  if (req.method === 'GET' && path === '/api/v1/payouts') {
    const status = url.searchParams.get('status');
    return send(res, 200, payouts.filter((p) => !status || p.status === status));
  }
  return err(res, 404, 'NOT_FOUND', 'No route');
});

seed();
server.listen(PORT, () => console.log(`PayGrid stub gateway on http://localhost:${PORT}  (sign in with ${DEMO_EMAIL} / ${DEMO_PASSWORD})`));

// All calls go through the gateway. Signing in sets an HttpOnly session cookie that page scripts cannot read, so there is
// nothing secret to keep in the browser's storage. Every call also sends X-Requested-With, which the gateway requires for
// cookie-authenticated requests (a cross-site page cannot add it).
const BASE = import.meta.env.VITE_API_URL ?? '';

export class ApiError extends Error {
  constructor(status, code, message, retryAfter) {
    super(message);
    this.status = status;
    this.code = code;
    this.retryAfter = retryAfter;
  }
}

async function request(method, path, { body, headers } = {}) {
  let res;
  try {
    res = await fetch(BASE + path, {
      method,
      credentials: 'same-origin',
      headers: {
        'X-Requested-With': 'paygrid-dashboard',
        ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}),
        ...headers
      },
      body: body !== undefined ? JSON.stringify(body) : undefined
    });
  } catch {
    throw new ApiError(0, 'NETWORK', 'Cannot reach the API. Check that the gateway is running on port 8080.');
  }
  const text = await res.text();
  let data = null;
  try { data = text ? JSON.parse(text) : null; } catch { /* non-JSON error page */ }
  if (!res.ok) {
    throw new ApiError(res.status, data?.code ?? `HTTP_${res.status}`, friendly(res.status, data),
      res.headers.get('Retry-After'));
  }
  return data;
}

function friendly(status, data) {
  if (data?.code === 'INVALID_CREDENTIALS' || data?.code === 'TOO_MANY_ATTEMPTS') return data.message;
  if (status === 401) return 'You are signed out. Sign in again.';
  if (status === 429) return 'Too many requests. Wait a moment and try again.';
  if (status === 503) return 'A backend service is not responding. Try again in a few seconds.';
  return data?.message ?? `Request failed (${status}).`;
}

export const api = {
  signUp: (name, email, password) => request('POST', '/api/v1/merchants', { body: { name, email, password } }),
  login: (email, password) => request('POST', '/api/v1/auth/login', { body: { email, password } }),
  logout: () => request('POST', '/api/v1/auth/logout'),
  me: () => request('GET', '/api/v1/auth/me'),
  listPayments: ({ status, page = 0, size = 20 }) =>
    request('GET', `/api/v1/payments?page=${page}&size=${size}${status ? `&status=${status}` : ''}`),
  countByStatus: async (statuses) => {
    const results = await Promise.all(statuses.map((s) => request('GET', `/api/v1/payments?size=1&status=${s}`)));
    return Object.fromEntries(statuses.map((s, i) => [s, results[i].total]));
  },
  createPayment: (body, idempotencyKey) =>
    request('POST', '/api/v1/payments', { body, headers: { 'Idempotency-Key': idempotencyKey } }),
  getPayment: (id) => request('GET', `/api/v1/payments/${id}`),
  events: (id) => request('GET', `/api/v1/payments/${id}/events`),
  // 404 means "not assessed yet" (the payment has not been authorized), which is not an error for the UI
  risk: async (id) => {
    try { return await request('GET', `/api/v1/payments/${id}/risk`); }
    catch (e) { if (e.status === 404) return null; throw e; }
  },
  act: (id, action, reason) =>
    request('POST', `/api/v1/payments/${id}/${action}`, action === 'fail' ? { body: { reason } } : {}),
  endpoints: () => request('GET', '/api/v1/webhooks/endpoints'),
  createEndpoint: (url) => request('POST', '/api/v1/webhooks/endpoints', { body: { url } }),
  deactivateEndpoint: (id) => request('DELETE', `/api/v1/webhooks/endpoints/${id}`),
  deliveries: (status) => request('GET', `/api/v1/webhooks/deliveries?size=50${status ? `&status=${status}` : ''}`),
  payoutSummary: (currency = 'INR') => request('GET', `/api/v1/payouts/summary?currency=${currency}`),
  payouts: (status) => request('GET', `/api/v1/payouts?size=50${status ? `&status=${status}` : ''}`),
  disputes: () => request('GET', '/api/v1/disputes?size=100'),
  sendEvidence: (id, text) => request('POST', `/api/v1/disputes/${id}/evidence`, { body: { text } }),
  redeliver: (id) => request('POST', `/api/v1/webhooks/deliveries/${id}/redeliver`)
};

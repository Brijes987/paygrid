# ADR 0009: Dashboard login (email, password, session cookie)

## Context
The dashboard asked for the merchant's API key and kept it in `sessionStorage`. Any script that ran in the page could read the
key, and the key can do everything (create payments, rotate itself). A key is meant for servers, not for people in browsers.

## Decision
Merchants sign in with an email and a password. The API key stays, for servers.

**Where it lives.** `merchant-service` owns the credentials (`merchant_users`, `login_sessions`). The gateway turns the session
cookie into a merchant id, the same way it turns an API key into one, and the services behind it see no difference.

**Passwords.** PBKDF2-HMAC-SHA256 with a random 16-byte salt per password and 600,000 rounds, from the JDK (no extra library). The
round count is stored inside the hash, so it can be raised later. Passwords are 10 to 128 characters; the upper limit keeps hashing
cost bounded. Comparison is constant time. An unknown email is checked against a decoy hash, so timing does not reveal which emails exist.

**Sessions.** A random 256-bit token in a cookie that is `HttpOnly` (scripts cannot read it), `SameSite=Strict` (other sites cannot
send it) and, behind HTTPS, `Secure`. The database stores only the SHA-256 of the token, so a copy of the database cannot sign in.
Sessions last 8 hours. Signing out deletes the row, and the gateway forgets the session at once. Another gateway replica could still
accept it for up to 5 seconds (its cache), which is the price of not asking merchant-service on every request.

**Guessing.** Five wrong passwords in a row lock the account for 15 minutes (the counter is saved even though the request fails).
The same `INVALID_CREDENTIALS` answer is given for a wrong password and an unknown email. Login is also limited per client address.

**CSRF.** Besides `SameSite=Strict`, any browser request that relies on the cookie and changes data (and login itself) must carry
`X-Requested-With: paygrid-dashboard`. A page on another origin cannot add that header without a CORS preflight, and the gateway does
not allow it, so such a request never reaches the API. API-key calls are not affected: the key is sent on purpose.

**Least exposure.** The gateway removes the `Cookie` header before forwarding, except to `/api/v1/auth/**`, so payment, ledger and the
other services never see it.

## Consequences
- The dashboard has nothing secret in browser storage. An injected script can still make calls while the page is open (the CSP limits it)
  but cannot copy a credential to use later.
- The cookie only works same-origin, so the dashboard must be served from the same origin as `/api` (nginx and the Vite proxy do this).
- Not done: password reset, email confirmation, two-factor sign-in, several users per merchant (the table allows it), a list of
  active sessions, and moving the sessions to Redis. Merchants created through the API without a password cannot sign in to the dashboard.
- Tested: the password hasher, the cookie flags, lockout and its reset, hashed storage, expiry, sign-out and the same-answer rule in
  merchant-service; cookie authentication, the CSRF header, cookie stripping and fast sign-out in the gateway; and the whole flow in a
  real browser against the dashboard stub.

# Backend implementation prompt: YeyoFone enterprise sign-in

Implement the backend contract below for the YeyoFone iOS, Android, and macOS clients. The clients are native public clients; they must never contain a client secret, FusionPBX admin/API credentials, or a shared signing secret. The backend owns identity federation, tenant discovery, authorization, SIP provisioning, credential rotation, and device revocation.

## Required user journey

1. A user enters their work email in YeyoFone.
2. YeyoFone asks the backend to discover the organization and create an authorization transaction.
3. The app opens the returned HTTPS authorization URL in the system browser. The browser flow authenticates with the organization's OIDC identity provider. Support SAML organizations by brokering SAML at the backend; the native apps still use the same API.
4. After successful identity authentication and enterprise policy checks, the backend redirects to the registered app callback with a short-lived, single-use authorization code and the original `state`.
5. The app verifies `state`, then exchanges the code and PKCE verifier with the backend.
6. The backend provisions or retrieves the user's authorized FusionPBX extension, creates a unique per-device SIP credential, and returns the SIP account configuration. The client stores the credential using its existing OS secure storage and registers the account.
7. The user can revoke a device from the account/security page. Revocation disables that device credential at the SIP platform and expires its YeyoFone session.

## API contract

Base URL is a deployment setting, HTTPS only. Version every path under `/v1`. JSON uses UTF-8. All timestamps are RFC 3339 UTC. Error responses use `{ "error": { "code": "...", "message": "safe user-facing message", "request_id": "..." } }`; never return SQL, provider tokens, SIP passwords, or internal exception text in errors.

### `POST /v1/enterprise/auth/start`

Request:

```json
{
  "email": "person@example.com",
  "platform": "ios|android|macos",
  "redirect_uri": "com.yeyofone.app://enterprise/callback",
  "code_challenge": "BASE64URL(SHA256(code_verifier))",
  "code_challenge_method": "S256",
  "state": "random-client-generated-value"
}
```

Response `200`:

```json
{
  "transaction_id": "opaque-id",
  "authorization_url": "https://login.example.com/enterprise/authorize?...",
  "expires_at": "2026-10-13T12:00:00Z"
}
```

The backend normalizes the email domain, discovers only an eligible tenant, rate limits and prevents account enumeration (same response shape and comparable timing for unknown/ineligible addresses), validates the redirect URI against a per-platform allowlist, binds state and PKCE challenge to a server-side transaction, and returns a short-lived HTTPS authorization URL. Do not put the email or other PII in the callback URL. The authorization URL must expire within 10 minutes.

### Browser callback

After successful OIDC (or backend-brokered SAML), redirect to the exact registered `redirect_uri` with `code` and `state`; on failure use `error` and `state`. The authorization code is random, single-use, expires within 60 seconds, and is bound to transaction, redirect URI, PKCE challenge, tenant, and authenticated subject. Never put access/ID/refresh tokens or SIP credentials in the callback. The authorization page must show the organization name and the account being used before consent/continue.

### `POST /v1/enterprise/auth/exchange`

Request:

```json
{
  "code": "single-use-code",
  "code_verifier": "original-random-verifier",
  "redirect_uri": "com.yeyofone.app://enterprise/callback",
  "platform": "ios|android|macos",
  "device_id": "stable-random-install-id",
  "device_name": "Pascal’s iPhone"
}
```

Response `200`:

```json
{
  "session": {
    "access_token": "opaque-or-signed-short-lived-token",
    "token_type": "Bearer",
    "expires_in": 900,
    "refresh_token": "rotating-refresh-token"
  },
  "user": { "id": "user-id", "display_name": "Person Name", "email": "person@example.com" },
  "organization": { "id": "tenant-id", "name": "Example Ltd" },
  "sip_account": {
    "account_id": "stable-account-id",
    "label": "Example Ltd · 204",
    "username": "204",
    "auth_username": "per-device-auth-name",
    "password": "unique-per-device-secret",
    "domain": "sip.example.com",
    "registrar_uri": "sips:sip.example.com:5061;transport=tls",
    "outbound_proxy": null,
    "port": 5061,
    "transport": "tls",
    "display_name": "Person Name",
    "expires_seconds": 300,
    "voicemail_number": "*97",
    "caller_id": "204",
    "stun_server": null,
    "turn_server": null,
    "turn_username": null,
    "turn_password": null,
    "srtp_required": true
  },
  "device": { "id": "device-id", "name": "Pascal’s iPhone", "created_at": "2026-10-13T12:00:00Z" }
}
```

The actual client model may omit unsupported nullable fields, but the backend must return the required account fields. `password` is a device-scoped SIP secret, not the employee's password and not a shared tenant secret. The backend must never return a FusionPBX administrator credential. Store only a verifier/hash on the backend where the SIP platform allows it; return the SIP secret only once over TLS. Ensure the SIP transport and registrar URI are supported by each current client before enabling a tenant for that platform. If a secure compatible transport is unavailable, return a safe `unsupported_sip_configuration` error rather than silently weakening transport security.

### `POST /v1/enterprise/session/refresh`

Use rotating refresh tokens. Request `{ "refresh_token": "...", "device_id": "..." }`; response returns a new access token and rotated refresh token. Detect reuse and revoke the token family. Refresh tokens must be kept in Keychain/Keystore/OS vault and must not be sent to analytics/logs.

### `GET /v1/enterprise/me`

Authorization: `Bearer <access_token>`. Returns user, organization and authorized device/account metadata only; never returns the SIP password again.

### `GET /v1/enterprise/devices`

Authorization bearer. Return devices owned by the current user, with IDs, display names, platform, created/last-seen timestamps, and revoked status. Do not expose device secrets.

### `DELETE /v1/enterprise/devices/{device_id}`

Authorization bearer. Revoke only a device authorized to the current user (or apply explicit tenant-admin authorization). Disable its per-device SIP credential at FusionPBX immediately, revoke its refresh-token family, and return `204`. Clients must also remove the local account and secure-stored password after successful revocation/sign-out. Make this operation idempotent.

### `POST /v1/enterprise/session/logout`

Authorization bearer. Revoke the current refresh-token family and optionally the current device credential when `revoke_device: true`; return `204`. Local sign-out must still clear tokens and credentials if the network is unavailable, while the UI clearly reports if remote device revocation could not be confirmed.

## Authorization and provisioning rules

- OIDC authorization code flow at the backend with PKCE/state/nonce validation; validate issuer, audience, signature, expiry, nonce, and email verification. Never trust an email claim alone for tenant membership.
- Enforce tenant domain and group/role allowlists, account status, licensing/seat limits, and admin provisioning policy before issuing SIP credentials.
- Map the authenticated subject to an existing FusionPBX extension by explicit tenant configuration. If automatic extension creation is enabled, use least privilege and a transaction-safe provisioning path. Do not infer extension privileges from user-supplied fields.
- Create one random SIP auth secret per device (at least 256 bits from a CSPRNG); support revoke/rotate per device. Prevent one device from retrieving another device's SIP credentials.
- Rate-limit start, exchange, refresh, and device-revocation endpoints; audit sign-in, provisioning, refresh reuse, and revocation without logging secrets or raw tokens.
- Use short-lived access tokens (about 15 minutes), rotating refresh tokens, audience/scope restriction, signing key rotation, TLS, CSRF defenses on browser endpoints, and strict CORS (native clients do not need broad CORS).
- Deep-link callbacks are externally triggerable. The apps must verify state, reject duplicate/expired callbacks, and never trust credential material from callback parameters.
- Provide tenant/admin setup documentation and health checks. Keep provider client secrets and FusionPBX API credentials in backend secret storage only.

## Required callback registrations

Register only the exact redirects that the product uses. Initial proposed native redirects (confirm bundle/application IDs before release):

- iOS: `com.yeyofone.app.Yeyofone://enterprise/callback` (current iOS bundle ID)
- Android: `com.yeyofone.app://enterprise/callback` with verified App Link preferred when a production HTTPS domain is available.
- macOS: `com.yeyofone.desktop://enterprise/callback`

Each authorization transaction accepts only the registered URI for its platform. Do not permit arbitrary redirect URIs.

## Client configuration and acceptance criteria

Provide an HTTPS `ENTERPRISE_API_BASE_URL` per environment. Empty/unconfigured values disable the enterprise sign-in action with a clear setup message; never fall back to localhost or HTTP in release builds. Backend implementer should provide a staging URL and test tenant before clients enable the entry point in production.

Acceptance criteria: unknown email does not reveal tenant existence; invalid state, verifier, redirect, code reuse, expired code and refresh-token reuse are rejected; no credentials appear in logs or callback URLs; a valid user receives one device-scoped SIP account; registration succeeds using the returned transport; revoking a device prevents future SIP registration; logout clears local secrets; each platform can resume from its callback after process/activity recreation.

## Paste-ready task for the backend coding agent

> Implement `ENTERPRISE-SIGN-IN-BACKEND-PROMPT.md` as the authoritative API contract for YeyoFone. First inspect the current backend architecture and reuse its existing identity, tenant, FusionPBX, database, secret-management, and deployment conventions. Implement the versioned endpoints, OIDC authorization and token validation, PKCE/state/nonce, anti-enumeration behavior, one-time app codes, per-device SIP provisioning, rotating sessions, device listing/revocation, audit events, rate limits, safe error schema, migrations, environment configuration, and staging setup. Do not change the contract without updating this document and coordinating a matching client change. Never put provider or FusionPBX admin secrets in native apps and never return a SIP password except once in the successful exchange response. Add server-side tests for the acceptance criteria, document environment variables and tenant onboarding, and report any fields or SIP transport constraints that cannot be met by the current FusionPBX deployment.

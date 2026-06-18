# Google Authentication Design

## Context

Realillust is prioritizing the B2C web image-checking flow before B2B API workflows. The Next.js client should allow anonymous image checks first, then use Google login to unlock authenticated usage and later account-based features.

The Spring Boot server already has the initial authentication skeleton:

- `com.realillust.auth.presentation.AuthV1Controller`
- `com.realillust.auth.application.AuthService`
- `com.realillust.user.domain.User`
- `com.realillust.common.presentation.security.SecurityConfig`

The server also already includes these relevant dependencies:

- `spring-boot-starter-security`
- `jjwt`
- `google-api-client`
- `google-api-client-gson`

## Goals

- Support Google login from the Next.js web client.
- Keep the authentication model compatible with future mobile clients.
- Use JWT access tokens for API authentication.
- Use an opaque refresh token stored in an HttpOnly cookie.
- Store refresh token hashes server-side in `sessions`.
- Support refresh token rotation.
- Keep active device count unlimited for now.
- Leave room for future API keys, user dashboards, billing, and B2B features.

## Non-Goals

- Do not use Spring Security OAuth2 redirect login for this MVP.
- Do not introduce a Next.js BFF authentication proxy.
- Do not store Google provider access tokens or refresh tokens unless a future feature needs Google API access.
- Do not implement active device count limits yet.
- Do not implement email/password login or verification tokens yet.

## Chosen Approach

The client obtains a Google ID token and sends it to the Spring API. The Spring API verifies the Google ID token, creates or finds the user, creates a login session, and returns Realillust-owned tokens.

```text
Next.js
-> Google login
-> Google ID token
-> POST /api/v1/auth/google
-> Spring verifies Google ID token
-> Spring creates or finds users/accounts
-> Spring creates sessions row
-> Spring returns access token in response body
-> Spring sets refresh token as HttpOnly cookie
```

This keeps Spring as the source of truth for authentication while allowing both web and mobile clients to use the same auth endpoints.

## Token Model

### Access Token

The access token is a Realillust JWT.

- Delivered in the response body.
- Stored by the Next.js client in memory.
- Sent on API requests with `Authorization: Bearer <accessToken>`.
- Short-lived.
- Recommended TTL: 30 minutes.

Claims should stay small:

```text
sub: user id
typ: access
iat
exp
```

`role` is optional for the first implementation. Add it when endpoint authorization needs role-level decisions such as `USER` and `ADMIN`. If `role` is included, keep the access token short-lived because role changes are not reflected until the token expires.

Email, display name, and profile image should not be required in the access token. The client can get user profile data from login response or `GET /api/v1/users/me`.

### Refresh Token

The refresh token is an opaque random token.

- Delivered only as an HttpOnly cookie.
- Not readable by JavaScript.
- Stored in the database only as a hash.
- Rotated on every successful refresh.
- Recommended TTL: 30 days.

The refresh token is not a JWT. Refresh token validation needs server-side state anyway because the server must check revocation, rotation, expiry, and reuse. An opaque token keeps the model simpler and avoids exposing internal claims.

## Cookie Policy

The Spring API should set the refresh token cookie directly.

Production recommendation for same-site subdomains such as `realillust.com` and `api.realillust.com`:

```text
Set-Cookie: refresh_token=<opaque-token>;
  HttpOnly;
  Secure;
  SameSite=Lax;
  Path=/api/v1/auth;
  Max-Age=2592000
```

Use `SameSite=None; Secure` only if the web client and API are deployed as truly cross-site origins where `Lax` does not send the cookie for refresh/logout calls.

Local development can use a relaxed profile:

```text
HttpOnly
Secure=false
SameSite=Lax
Path=/api/v1/auth
```

If the deployed domains are:

```text
web: https://realillust.com
api: https://api.realillust.com
```

then the Next.js client must call auth endpoints with credentials:

```text
credentials: "include"
```

Spring CORS must allow the web origin and credentials.

## Configuration Properties

Use `@ConfigurationProperties` instead of scattered `@Value` fields. Token and cookie TTL values should be typed as `java.time.Duration` so the configuration stays explicit and readable.

Example:

```yaml
realillust:
  auth:
    access-token:
      secret: ${REALILLUST_AUTH_ACCESS_TOKEN_SECRET}
      ttl: 30m
    refresh-token:
      ttl: 30d
      cookie-name: refresh_token
      cookie-path: /api/v1/auth
      same-site: Lax
      secure: true
    google:
      client-id: ${REALILLUST_AUTH_GOOGLE_CLIENT_ID}
    cors:
      allowed-origins:
        - https://realillust.com
```

Recommended property classes:

```text
AuthProperties
AuthProperties.AccessTokenProperties
AuthProperties.RefreshTokenProperties
AuthProperties.GoogleProperties
AuthProperties.CorsProperties
```

Recommended Kotlin field types:

```text
accessToken.ttl: Duration
refreshToken.ttl: Duration
```

## Data Model

### users

`users` represents the Realillust user.

Recommended fields:

```text
id
name
email
email_verified_at
profile_image_url
role
created_at
updated_at
```

`profile_image_url` is the OAuth provider profile image URL, such as the Google profile picture URL. It is not an uploaded inspection image managed by Realillust storage.

### accounts

`accounts` represents an external login account connected to a Realillust user.

Recommended fields:

```text
id
user_id
type
provider
provider_account_id
email
created_at
updated_at
```

Rules:

```text
unique(provider, provider_account_id)
```

For Google, `provider_account_id` is the Google ID token payload `sub`. This is the stable provider identifier and should be preferred over email for account linking.

### sessions

`sessions` stores refresh token lifecycle records.

Recommended fields:

```text
id
session_family_id
user_id
refresh_token_hash
expires_at
revoked_at
rotated_at
user_agent
created_at
updated_at
```

Recommended indexes:

```text
unique(refresh_token_hash)
index(user_id)
index(session_family_id)
index(expires_at)
```

`session_family_id` groups refresh token rotations that belong to the same logical login device/session. Active device count is unlimited for now, but this field keeps future device management and reuse detection straightforward.

`user_agent` is stored to help identify browser/device sessions in logs and future account security screens. `ip_address` and `replaced_by_session_id` are intentionally left out of the MVP schema. Rotation can still be understood through `session_family_id` and `rotated_at`.

## Login Flow

```mermaid
sequenceDiagram
    autonumber

    participant U as User
    participant W as Next.js Web
    participant G as Google
    participant S as Spring API
    participant DB as Database

    U->>W: Click Google login
    W->>G: Google login
    G-->>W: Google ID token

    W->>S: POST /api/v1/auth/google with idToken
    S->>S: Verify Google ID token
    S->>DB: Find account by provider + providerAccountId

    alt Existing account
        DB-->>S: User + Account
    else New account
        S->>DB: Create user
        S->>DB: Create account
    end

    S->>DB: Create session with refresh_token_hash
    S-->>W: Set-Cookie refresh_token
    S-->>W: accessToken + user
    W->>W: Store access token in memory
```

Login response body:

```json
{
  "accessToken": "...",
  "tokenType": "Bearer",
  "expiresIn": 1800,
  "user": {
    "id": 1,
    "email": "user@example.com",
    "name": "User",
    "imageUrl": "https://example.com/profile.png"
  }
}
```

## Refresh Flow

On refresh success, both tokens are renewed:

- A new access token is returned in the body.
- A new opaque refresh token is set in the HttpOnly cookie.
- The old session row is marked as rotated.
- A new session row is created.

```mermaid
sequenceDiagram
    autonumber

    participant W as Next.js Web
    participant S as Spring API
    participant DB as Database

    W->>S: POST /api/v1/auth/refresh with refresh cookie
    S->>S: Hash refresh token
    S->>DB: Find session by refresh_token_hash

    alt Active session
        S->>S: Check expires_at, revoked_at, rotated_at
        S->>DB: Mark old session rotated_at
        S->>DB: Create new session in same session_family_id
        S-->>W: Set-Cookie new refresh_token
        S-->>W: New accessToken
    else Invalid session
        S-->>W: 401 and clear refresh cookie
    end
```

Refresh response body:

```json
{
  "accessToken": "...",
  "tokenType": "Bearer",
  "expiresIn": 1800
}
```

## Logout Flow

```text
POST /api/v1/auth/logout
```

Behavior:

- Read refresh token cookie.
- Hash refresh token.
- Find matching session.
- Mark it as revoked.
- Clear the refresh token cookie.
- Client removes access token from memory.

The initial MVP only needs current-session logout. Logout-all can be added later by revoking all active sessions for a user.

## Next.js Client Flow

### App Startup

On page refresh, the in-memory access token is gone. The client should try to restore login state through refresh.

```mermaid
flowchart TD
    A["App starts"] --> B{"Access token in memory?"}
    B -- "Yes" --> C["Use current auth state"]
    B -- "No" --> D["POST /api/v1/auth/refresh with credentials"]
    D --> E{"Refresh success?"}
    E -- "Yes" --> F["Store new access token"]
    E -- "No" --> G["Stay anonymous"]
```

### API Request

```mermaid
flowchart TD
    A["API request"] --> B["Attach Authorization header if access token exists"]
    B --> C{"Response 401 ACCESS_TOKEN_EXPIRED?"}
    C -- "No" --> D["Return response or error"]
    C -- "Yes" --> E["POST /api/v1/auth/refresh"]
    E --> F{"Refresh success?"}
    F -- "Yes" --> G["Store new access token"]
    G --> H["Retry original request once"]
    F -- "No" --> I["Clear auth state"]
```

The client must deduplicate concurrent refresh calls. If multiple requests fail with access token expiry at the same time, only one refresh request should be in flight. Other requests should wait for the same refresh promise.

## Error Handling

Recommended server error codes:

```text
ACCESS_TOKEN_EXPIRED
INVALID_ACCESS_TOKEN
REFRESH_TOKEN_MISSING
REFRESH_TOKEN_EXPIRED
REFRESH_TOKEN_REVOKED
REFRESH_TOKEN_REUSED
UNAUTHORIZED
```

Client behavior:

```text
ACCESS_TOKEN_EXPIRED:
  try refresh, then retry original request once

INVALID_ACCESS_TOKEN:
  clear auth state

REFRESH_TOKEN_MISSING:
  clear auth state or stay anonymous

REFRESH_TOKEN_EXPIRED:
  clear auth state and clear cookie

REFRESH_TOKEN_REVOKED:
  clear auth state and clear cookie

REFRESH_TOKEN_REUSED:
  clear auth state and clear cookie
```

Refresh token reuse detection:

- If a rotated refresh token is used again, treat it as suspicious.
- Revoke the matching `session_family_id`.
- Return `REFRESH_TOKEN_REUSED`.
- The MVP does not need to revoke every session for that user.

## Public and Protected Endpoints

Public endpoints:

```text
POST /api/v1/auth/google
POST /api/v1/auth/refresh
POST /api/v1/auth/logout
POST /api/v1/checks/sync
```

Protected endpoints:

```text
GET /api/v1/users/me
future user history endpoints
future API key management endpoints
future billing endpoints
```

`POST /api/v1/checks/sync` should support both anonymous and authenticated requests. If an access token is present and valid, the server handles the check as a logged-in user. If no access token is present, the server applies anonymous usage limits.

## Spring Security Boundary

Spring Security should handle:

- `SecurityFilterChain`
- CORS configuration
- endpoint authorization
- JWT access token filter
- `SecurityContext` population
- authentication and authorization error responses

Application code should handle:

- Google ID token verification
- user/account creation and lookup
- access token issuing
- refresh token generation, hashing, rotation, and revocation
- session cleanup policy

## Package Layout

Recommended package layout:

```text
com.realillust.auth.presentation
  AuthV1Controller

com.realillust.auth.application
  AuthService
  TokenProvider
  TokenService
  SessionService
  GoogleTokenVerifier
  AccountRepository
  SessionRepository

com.realillust.auth.domain
  Account
  AccountProvider
  AccountType
  Session

com.realillust.auth.infra.google
  GoogleTokenVerifierImpl

com.realillust.auth.infra.jwt
  JjwtTokenProvider

com.realillust.auth.infra.persistence
  AccountJpaRepository
  AccountRepositoryImpl
  SessionJpaRepository
  SessionRepositoryImpl

com.realillust.common.presentation.security
  SecurityConfig
  JwtAuthenticationFilter
  UserPrincipal

com.realillust.user.domain
  User
```

`User` should remain outside `auth.domain` because it will be used by image checks, future billing, API keys, and account-level features.

`TokenProvider` is an application-layer port. `JjwtTokenProvider` is the infrastructure implementation that uses JJWT. Application services should depend on `TokenProvider`, not on the concrete JWT implementation.

## Session Cleanup

Expired, revoked, and rotated session rows should not be kept forever.

MVP behavior:

- Keep all rows initially.
- Add a scheduled cleanup later.

Target cleanup policy:

```text
ACTIVE sessions:
  keep

ROTATED / REVOKED / EXPIRED sessions:
  keep for 30-90 days, then delete
```

Rows are kept temporarily so the server can detect reuse of a rotated refresh token.

## Testing Strategy

Server tests should cover:

- Google login creates a new user/account/session.
- Google login finds an existing account.
- Login response sets refresh cookie and returns access token.
- Access token authenticates protected endpoints.
- Missing access token fails protected endpoints.
- Expired access token returns `ACCESS_TOKEN_EXPIRED`.
- Refresh with active refresh token rotates session and returns a new access token.
- Refresh with missing cookie returns `REFRESH_TOKEN_MISSING`.
- Refresh with expired session returns `REFRESH_TOKEN_EXPIRED`.
- Refresh with rotated token returns `REFRESH_TOKEN_REUSED`.
- Logout revokes the current session and clears the cookie.

Client tests should cover:

- Login stores access token and user state.
- App startup refresh restores auth state.
- App startup refresh failure keeps anonymous state.
- Expired access token triggers one refresh and retries the original request.
- Concurrent 401 responses share one refresh request.
- Refresh failure clears auth state.

## Open Future Extensions

- API key issuance and API key authentication filter.
- Login device list and per-device logout.
- Logout all devices.
- Active device count limits by plan.
- Email verification and `verification_tokens`.
- Audit table for security events.
- Mobile secure storage for refresh token.

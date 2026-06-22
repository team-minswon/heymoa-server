# Cookie-Based OAuth Authentication Design

Date: 2026-06-22

## Scope

This design improves the existing authentication implementation in this repository. It does not define a greenfield auth system. Existing package boundaries, application services, repositories, and entities should be preserved unless a change is required for the cookie-based OAuth flow.

The backend uses Spring Boot 4, Spring Security 7, Kotlin, and PostgreSQL. The frontend uses Next.js and TanStack Query.

## Confirmed Decisions

- Google OAuth2 login is the only login provider for the MVP.
- The backend issues its own access token and refresh token after OAuth2 login.
- Access token is a JWT.
- Refresh token is an opaque random token.
- Both tokens are delivered to the browser as HttpOnly cookies.
- The frontend sends cookies with API requests using `credentials: "include"`.
- The canonical "current user" endpoint is `GET /api/v1/users/me`.
- `GET /api/v1/auth/me` will not be added for this design.
- Refresh token rotation is kept for the MVP.
- Refresh token reuse detection is a later improvement.
- Spring Security CSRF protection is disabled for the MVP.
- CSRF risk and the future mitigation point must remain documented.

## Routes

Backend auth routes:

- `GET /api/v1/auth/oauth2/authorize/google`
- `GET /api/v1/auth/oauth2/callback/google`
- `POST /api/v1/auth/refresh`
- `POST /api/v1/auth/logout`

Current user route:

- `GET /api/v1/users/me`

The frontend should treat `/api/v1/users/me` as the canonical endpoint for login state and user bootstrap.

## Domain Model

### User

`users` represents an internal application user.

Google OAuth fields map as follows:

- Google `email` -> `User.email`
- Google `email_verified` -> `User.emailVerified`
- Google `name` -> `User.name`
- Google `picture` -> `User.image`

`User.email` remains unique. This is useful for application-level user identity, but OAuth account lookup must not rely only on email.

### Account

`accounts` links an internal user to an external OAuth account.

- `providerId` is `"google"` for Google accounts.
- `accountId` stores the Google `sub` claim.
- `unique(provider_id, account_id)` is required.

Google `sub` is the stable provider account identifier and should be preferred over email for OAuth account lookup.

### Session

`sessions` represents browser/device login sessions backed by refresh tokens.

The table name `sessions` remains because the row represents a login session, not only a token. This also leaves room for multi-device session management later.

`Session.token` and the `sessions.token` column remain named `token`. The value stored there is not the raw refresh token. It is the HMAC hash of the raw refresh token.

MVP fields:

- `user_id`
- `token`
- `expires_at`
- `revoked_at`
- `ip_address`
- `user_agent`
- audit fields

Later session-management fields can include `last_used_at`, `rotated_at`, `device_name`, `replaced_by_session_id`, and `revoked_reason`. They are out of scope for the MVP.

`userId: Long` remains instead of adding JPA relationships. This matches the current repository and service boundaries and avoids unnecessary lazy-loading concerns.

## OAuth2 Login Flow

1. The user clicks login in Next.js.
2. The frontend navigates the browser to `/api/v1/auth/oauth2/authorize/google`.
3. If the user should return to the current frontend route after login, the frontend sends only an internal path as `returnTo`.
4. The backend starts Google OAuth2 login.
5. Google redirects to `/api/v1/auth/oauth2/callback/google`.
6. Spring Security handles the OAuth2 callback.
7. The success handler extracts Google `sub`, `email`, `email_verified`, `name`, and `picture`.
8. The backend finds or creates `User`.
9. The backend finds or creates `Account`.
10. The backend issues an access token JWT.
11. The backend issues an opaque refresh token.
12. The backend stores only the refresh token hash in `sessions.token`.
13. The backend sets both `access_token` and `refresh_token` cookies.
14. The backend redirects the browser to the frontend callback URL.
15. The frontend callback page confirms login state and navigates to the final return path.

## Return Path Handling

The MVP should support returning the user to the page they came from after login.

Only internal frontend paths are accepted. Absolute URLs are rejected. This prevents open redirect vulnerabilities.

Valid examples:

- `/`
- `/editor`
- `/editor/123`
- `/settings/profile?tab=account`

Invalid examples:

- `https://evil.example/path`
- `//evil.example/path`
- `javascript:alert(1)`

Recommended frontend start URL:

```text
{API_BASE_URL}/api/v1/auth/oauth2/authorize/google?returnTo={encodedInternalPath}
```

Recommended success redirect:

```text
{FRONTEND_BASE_URL}/auth/callback?returnTo={encodedInternalPath}
```

The backend should validate and preserve only the internal return path. The implementation can store it in a short-lived HttpOnly cookie associated with the OAuth2 authorization request, or inside the existing authorization request repository if that remains reliable.

If `returnTo` is missing or invalid, the backend should fall back to `/`.

The current `HttpCookieOAuth2AuthorizationRequestRepository` serializes `OAuth2AuthorizationRequest` into a cookie. During implementation, verify this is stable with Spring Security 7 and the configured Jackson version. If it is brittle, replace it with a repository that stores only the necessary authorization request values plus the validated return path.

## Cookie Policy

Access token cookie:

- Name: `access_token`
- HttpOnly: `true`
- Secure: `true`
- SameSite: `Lax`
- Path: `/`
- Domain local: `localhost`
- Domain production: `.realillust.com`
- Max age: access token TTL, 30 minutes

Refresh token cookie:

- Name: `refresh_token`
- HttpOnly: `true`
- Secure: `true`
- SameSite: `Lax`
- Path: `/`
- Domain local: `localhost`
- Domain production: `.realillust.com`
- Max age: refresh token TTL, 30 days

OAuth2 temporary cookies should also be HttpOnly, Secure, SameSite=Lax, and short-lived.

Logout expires both `access_token` and `refresh_token`.

## Spring Security Design

Keep Spring Security's OAuth2 login and OAuth2 Resource Server flows.

`oauth2Login`:

- `authorizationEndpoint.baseUri = "/api/v1/auth/oauth2/authorize"`
- `redirectionEndpoint.baseUri = "/api/v1/auth/oauth2/callback/*"`
- Existing success and failure handlers remain the integration points.

`oauth2ResourceServer().jwt()`:

- Keep JWT validation in Spring Security.
- Add a custom `BearerTokenResolver` that reads the JWT from the `access_token` cookie.
- Prefer this over a custom `OncePerRequestFilter`.

Reasoning:

- `BearerTokenResolver` keeps the standard Resource Server authentication path.
- JWT decoding, authentication entry point behavior, and `JwtAuthenticationConverter` remain centralized in Spring Security.
- A custom filter would duplicate work Spring Security already provides.

Authorization:

- Permit OAuth2 authorization and callback paths.
- Permit `POST /api/v1/auth/refresh`.
- Permit `POST /api/v1/auth/logout`.
- Require authentication for `GET /api/v1/users/me`.
- Require authentication by default for other API routes.

`POST /api/v1/auth/logout` is permitted so it can clear cookies even when the access token has already expired. It uses the refresh token cookie to revoke the session if present.

## Token Behavior

### Access Token

- JWT.
- TTL: 30 minutes.
- Subject: `userId` only.
- No role or permission claims for the MVP.
- Not stored in DB.
- Sent only as `access_token` HttpOnly cookie.

### Refresh Token

- Opaque random token.
- TTL: 30 days.
- Raw token is sent only as `refresh_token` HttpOnly cookie.
- DB stores only the HMAC hash.
- Refresh token rotation is enabled.

Refresh behavior:

1. Read `refresh_token` cookie.
2. Hash the raw token.
3. Lock and find the session by hashed token.
4. Reject missing, unknown, revoked, or expired sessions.
5. Generate a new access token.
6. Generate a new refresh token.
7. Update the same session row with the new hash, expiry, IP address, and user agent.
8. Set both cookies.

Reuse detection is not part of the MVP. If an old refresh token is used after rotation, it will simply fail because no current session row matches that hash.

## CSRF Decision

Spring Security CSRF protection is disabled for the MVP.

This is acceptable only with the following constraints:

- Cookies use `SameSite=Lax`.
- Cookies use `Secure=true`.
- Cookies use `HttpOnly=true`.
- CORS allows only the frontend origins.
- CORS credentials are allowed only for those origins.
- Sensitive state-changing APIs remain limited during MVP.

Cookie-based auth is CSRF-relevant because browsers attach cookies automatically. Before adding important state-changing APIs such as account deletion, billing, profile mutation, or paid image generation, add CSRF protection.

Future options:

- Double-submit CSRF token.
- Spring Security CSRF token repository with a JavaScript-readable CSRF token cookie.

## CORS

Local:

- Frontend: `http://localhost:3000`
- Backend: `http://localhost:8080`

Production:

- Frontend: `https://realillust.com`
- Backend: `https://api.realillust.com`

CORS policy:

- `allowedOrigins` includes only configured frontend origins.
- `allowCredentials = true`.
- Allowed methods include `GET`, `POST`, `PUT`, `PATCH`, `DELETE`, and `OPTIONS`.
- Allowed headers can remain broad for the MVP, but origins must stay strict.

Because production cookies use `.realillust.com`, the browser can send the cookies to both `realillust.com` and `api.realillust.com`. API calls still require `credentials: "include"` on the frontend.

## Backend Changes Needed

Required changes:

- Add access token cookie properties.
- Extend `AuthCookieWriter` so it can create and expire access token cookies as well as refresh token cookies.
- Update OAuth2 success handler to set both cookies.
- Update refresh endpoint to set both cookies.
- Update logout endpoint to expire both cookies.
- Add a cookie-based `BearerTokenResolver` for `access_token`.
- Wire the resolver into `oauth2ResourceServer`.
- Preserve `/api/v1/users/me` as the canonical current user endpoint.
- Add return path validation and propagation for OAuth2 login.

Existing choices to preserve:

- Keep `sessions` table name.
- Keep `Session.token` and `sessions.token` names.
- Keep refresh token rotation.
- Keep `userId: Long` columns instead of JPA relationships.
- Keep `unique(provider_id, account_id)`.

## Frontend Flow

### Login Button

The login button should navigate the browser, not call fetch.

The frontend computes the current internal path and passes it as `returnTo`.

Example:

```ts
const returnTo = window.location.pathname + window.location.search
window.location.href =
  `${API_BASE_URL}/api/v1/auth/oauth2/authorize/google?returnTo=${encodeURIComponent(returnTo)}`
```

The frontend should send only an internal path. The backend still validates it.

### OAuth Callback Page

Recommended route:

```text
/auth/callback
```

Recommended behavior:

1. Read `returnTo` from the query string.
2. Call `GET /api/v1/users/me` with `credentials: "include"`.
3. If it succeeds, seed or invalidate the TanStack Query `me` cache so the app has the current user.
4. Navigate to the return path provided by the backend, falling back to `/` if it is missing or malformed.
5. If it fails, navigate to the login page.

This `me` call is not required for cookie security. It is for frontend state synchronization. A simpler alternative is to navigate directly to the return path and let protected layouts call `/api/v1/users/me`. The callback-page approach is preferred because login completion, failure handling, and cache priming stay centralized.

### API Client

All API requests should include cookies:

```ts
fetch(url, {
  credentials: "include",
})
```

For TanStack Query, wrap this behavior in a shared API client rather than repeating it per query.

### 401 and Refresh Handling

For normal API requests:

1. If a request returns 401, call `POST /api/v1/auth/refresh`.
2. If refresh succeeds, retry the original request once.
3. If refresh fails, clear the `me` query cache and navigate to login.
4. If the retried original request still returns 401, stop and navigate to login.

Do not run refresh handling for:

- The refresh request itself.
- Logout.
- OAuth callback routes.
- Requests explicitly marked as public.

Because refresh token rotation is enabled, multiple concurrent 401 responses must share one refresh request.

Recommended shape:

```ts
let refreshPromise: Promise<void> | null = null

async function refreshOnce() {
  if (!refreshPromise) {
    refreshPromise = fetch(`${API_BASE_URL}/api/v1/auth/refresh`, {
      method: "POST",
      credentials: "include",
    })
      .then((response) => {
        if (!response.ok) throw new Error("refresh failed")
      })
      .finally(() => {
        refreshPromise = null
      })
  }

  return refreshPromise
}
```

If access and refresh cookies are both missing, the frontend cannot know that directly because the cookies are HttpOnly. It will attempt refresh after a 401. The backend will return 401 for missing refresh token, and the frontend then treats the user as logged out.

### Logout

Logout calls:

```text
POST /api/v1/auth/logout
```

with `credentials: "include"`.

After logout succeeds, clear the `me` query cache and navigate to a public page.

## Error Handling

- Missing, expired, malformed, or invalid access token returns 401 through the security entry point.
- Missing, unknown, expired, or revoked refresh token returns 401.
- Logout succeeds even if no refresh token is present.
- OAuth2 login failure redirects to the configured frontend failure URL with a short error code if needed.

Do not expose raw token parsing or validation details in API responses.

## E2E Verification Scope

Only critical E2E tests are required for this design.

Required E2E coverage:

- OAuth2 success handler path creates or finds user/account/session and sets both token cookies.
- Cookie access token authenticates `GET /api/v1/users/me`.
- Expired or missing access token causes 401 on `GET /api/v1/users/me`.
- Valid refresh token rotates the session token and sets both new cookies.
- Missing, revoked, expired, or unknown refresh token returns 401.
- Logout revokes the session and expires both cookies.

Avoid broad unit-test expansion unless implementation reveals isolated logic that is risky and cheap to test directly.

## Out Of Scope

- Role and permission claims.
- Multiple OAuth providers.
- Refresh token reuse detection.
- Session management UI.
- Device naming.
- CSRF token implementation.
- `GET /api/v1/auth/me`.
- Authorization header support for access tokens.

## Open Implementation Notes

- Verify whether local `Secure=true` cookies work in the actual local browser setup. The requirement says secure cookies are available locally, so the design keeps `Secure=true`.
- Confirm Spring Security 7 compatibility of cookie-serialized `OAuth2AuthorizationRequest`. If unstable, replace the repository with a smaller purpose-built cookie format.
- Ensure cookie expiration uses the same domain and path as cookie creation, otherwise browser deletion may fail.

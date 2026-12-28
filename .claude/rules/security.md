---
paths:
  - "app/src/main/java/**/config/**"
  - "modules/*/src/main/java/**/security/**"
  - "modules/*/src/main/java/**/auth/**"
  - "modules/*/src/main/java/**/presentation/**"
  - "modules/*/src/main/java/**/core/application/**"
  - "modules/*/src/main/java/**/core/infrastructure/**"
  - "modules/media-library/src/main/java/**"
  - "app/src/main/resources/application*.yml"
---
# Security rules
- One SecurityFilterChain for the whole app (app/.../config/SecurityConfig.java). Stateless; CSRF is off because no
  cookie authenticates an API call except the refresh cookie below (SameSite=Strict, path-scoped, Origin-checked).
  DispatcherType.ERROR is permitted on purpose: it renders a request the chain already decided (SV-069).
- Access token (ADR-001): short-lived JWT, read only from `Authorization: Bearer` (JWTRequestFilter); the API sets
  and reads no access-token cookie. Paths that never take a token: JWTRequestFilter.PUBLIC_PATHS and the public
  lists of SecurityConfig.
- Refresh token only in the cookie `sv_refresh` (`__Secure-sv_refresh` in prod, app.auth.refresh-cookie.name):
  Path=/api/v1/auth/session, host-only (no Domain), HttpOnly, SameSite=Strict, Secure (off only in the `lan`
  profile). Never in a response body. Refresh and logout also need an allowed Origin (RefreshOriginGuard).
- Refresh endpoint: POST /api/v1/auth/session/refresh only; rotate refresh tokens on use (keep reuse detection).
- The legacy auth paths (/api/auth, /api/users/command, /api/user/query) and the cookie-jwt / cookie-jwt-rf cookies
  were removed (LegacyAuthPathsRemovedApiTest); never re-add them.
- Authorization: deny by default; every endpoint has an explicit rule (SecurityConfig path rule or @PreAuthorize,
  which uses the role hierarchy), and the use case checks ownership or scope (a landlord edits only their own
  listings, a SALE sees only own leads), not only roles. An API test proves the IDOR case. The chain ends in
  anyRequest().authenticated(), so an endpoint with no rule of its own is open to every signed-in user.
- Take the actor from the security principal (AuthenticatedUser), never from the request body, query or path.
- Field level: a response DTO carries only what the caller's role may see; a request DTO has no field the caller may
  not set (mass assignment).
- A public request does not reveal through its response, log or error whether an account exists, beyond what the
  security spec approved (auth-email-access BR-7).
- Input: every request DTO is a @Valid record with bounds (@NotBlank, @Size, @Min/@Max, @Pattern); SQL only through
  JPA or bound parameters, never string concatenation; never return exception messages, stack traces or request values
  in an error. Text that reaches PostgreSQL, a query parameter included, refuses NUL (U+0000), or it answers 500
  (SV-087): @StorableText on the texts of an acquisition request, SurveyText in survey-service. Keep spring.jackson.datatype.enum.fail-on-numbers-for-enums on: without it a JSON number
  selects an enum by ordinal.
- CORS allow-list from app.cors.allowed-origins per profile; allowCredentials=true; never "*".
- No PII (phone, ID card number, email, address) in logs. The username, when an account has one, is a phone number: log
  the user id or a fixed reason code (SV-009). Bound any client-controlled value in a log line and strip CR/LF
  (log injection) with LogText.of (shared-service). ID card numbers
  stay encrypted (CryptoService). Keep logServerErrorDetail=false: PostgreSQL error text would log row values.
- Secrets come from env vars only (${...} placeholders). Never add a literal secret to application*.yml. The dev-only
  values of `application-dev.yml` and `application-test.yml` are the exception: `DeployConfigGuard` refuses them outside
  the profiles dev, test and lan. A new required key goes into its `KEYS`, and a new dev or test value of a key into its
  fingerprints (`DeployConfigGuardTest` is red otherwise). No two of these keys, the database password, the mail
  password, the service keys and the retired ID card keys hold one value, except that the listing report key may equal the
  acquisition key; the guard refuses it. A refusal names the
  variable, never its value.
- OTPs compared in Java use MessageDigest.isEqual; passwords go through PasswordEncoder. A new high-entropy token is
  stored hashed and found by its hash, as refresh, registration and password reset tokens are. A stored one-time code
  goes through OtpHasher (keyed HMAC, AUTH_OTP_HASH_KEY): a plain hash of six digits falls to a reader of the table.
  Randomness comes from SecureRandom or UUID.randomUUID, never Random.
- Keep rate-limit rules (app.security.rate-limit.rules) in sync when adding public endpoints; a rule of GET
  counts HEAD too. The limiter is in memory,
  per instance, and keys on getRemoteAddr(): never read X-Forwarded-For yourself, any client can spoof it.
  server.forward-headers-strategy is not set in any profile: behind a proxy, getRemoteAddr() is the proxy (SV-016, SV-017).
  The one-VM test environment sets it in its env file (scripts/ops/env/test-env.env.example): `native`, with
  server.tomcat.remoteip.internal-proxies matching only Caddy's fixed address, and Caddy replacing or dropping the
  client's forwarding headers; scripts/ops/test-env/smoke.sh checks (c) and (d) prove it on a running stack. Never
  `framework`, which trusts every client's headers. The start-up guard against a wrong setting is still pending (SV-016).
- ChecklistSaveLimiter is in memory and per instance too, but keys on the user id: the checklist saves of a minute and
  those in progress (app.survey.checklist).
- A path filter matches like MVC and Security (PathPattern on RequestPath), never with UrlPathHelper, which decodes with
  the request's charset (SV-019). Check a new filter's order against CORS, rate limit and JWT.
- `JsonBodyLimitFilter` (app) bounds the body of a POST, PUT and PATCH under `/api/v1`: 16 KiB for `auth` and `me`, 1 MiB
  for the rest, and the contract gets the 413 from the same rule, so a new write needs nothing for either. A filter that
  closes a write route it bounds runs before it (order -2 or lower). The routes with a rule of their own are named in it: the photo
  uploads, the routes with a stricter filter and the listing report. A new one there bounds its own body, and is a
  security change (SV-053).
- Uploads follow ADR-011: type and size checked on the server, no path from user input, no public listing. Listing
  photo uploads also follow ADR-013 (`listing-media.md`): survey media stay private, and a listing photo becomes
  public only as the copy ADR-013 decision 4 describes, never by opening a private bucket.
- The server never fetches a URL taken from a request (SSRF). A new outbound call has a fixed or allow-listed host and
  a timeout, and its response is untrusted input.
- The actuator exposes `health` alone, without details or components to anybody (SV-098): GET /actuator/health is public
  and says UP or DOWN, from the database and nothing else (HealthEndpointApiTest). JWTRequestFilter skips
  `/actuator/**`, so there is no signed-in caller there and every other actuator path answers 401. Exposing another
  endpoint, a detail or another health contributor is a security change; so is any new public docs path
  (application-prod.yml turns the API docs off). The health path has no rate-limit rule, as a fail-safe:
  the start-up guard for the forwarded address is not built (SV-016), and if a wrong setting makes every caller share
  the proxy's address, a stranger could turn the host's own check into a 429. With correct client addresses that does
  not happen, so weigh a rule again once the guard exists: the limiter takes rules under `/api/v1/` only and stops the
  start-up on another path, so that needs a code change, or a limit at the proxy. A call borrows a pool connection
  twice, the same kind of cost as GET /api/v1/public/provinces; an endpoint cache would not help (any
  query parameter skips it).
- Some items adapted from ECC skills/springboot-security (commit 76aaa77, MIT, Copyright (c) 2026 Affaan Mustafa);
  its Supabase, session-cookie and BFF examples do not apply. See ../docs/setup/AI_FLOW.md section 12.

References: [OWASP API Security Top 10 2023](https://api-security.owasp.org/editions/2023/en/0x11-t10) (API1, API3, API4,
API5, API7, API8, API10); OWASP cheat sheets [REST](https://cheatsheetseries.owasp.org/cheatsheets/REST_Security_Cheat_Sheet.html),
[Authorization](https://cheatsheetseries.owasp.org/cheatsheets/Authorization_Cheat_Sheet.html),
[Mass Assignment](https://cheatsheetseries.owasp.org/cheatsheets/Mass_Assignment_Cheat_Sheet.html),
[Logging](https://cheatsheetseries.owasp.org/cheatsheets/Logging_Cheat_Sheet.html);
Spring Security [authorizing requests](https://docs.spring.io/spring-security/reference/servlet/authorization/authorize-http-requests.html).

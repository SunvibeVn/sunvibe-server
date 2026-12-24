---
paths:
  - "modules/*/src/main/java/**/presentation/controller/**"
  - "modules/*/src/main/java/**/presentation/dto/**"
  - "modules/*/src/main/java/**/presentation/converter/**"
  - "modules/*/src/main/java/**/presentation/resolver/**"
  - "modules/*/src/main/java/**/presentation/exception/**"
  - "**/src/main/java/**/*Controller.java"
  - "app/src/main/java/**/*ExceptionHandler.java"
  - "api/openapi.json"
---
# Controller rules
- Thin controllers: validate the request DTO (@Valid record), convert it to a Command with a
  presentation converter, call one UseCase, map the result to a response DTO.
- Inject UseCase interfaces only; never repositories, adapters or JPA entities.
- Every endpoint: OpenAPI annotations (@Operation summary, @ApiResponse per error code)
  and an explicit auth rule (public paths are listed in app/.../config/SecurityConfig.java).
- After changing any endpoint or DTO: ./gradlew exportOpenApi and commit api/openapi.json.
- New paths: /api/v1/<resource>, plural nouns, kebab-case. Do not copy the legacy auth paths.
  A state change is usually a noun sub-resource (.../cancellation, .../decision, .../status-changes).
  Exception (ADR-008): the auth actions under /api/v1/auth/** and /api/v1/me/** are verb paths
  (login, session/refresh, password-reset/complete, password/change); do not add verb paths elsewhere unless
  ../docs/rebuild/13-api-contracts.md or an approved spec names one (.../assign and .../hold exist).
- Errors: throw application/domain exceptions; the shared handlers return
  vn.sunvibe.shared.dto.response.error.ErrorResponse. Never leak exception messages or stack traces.

## Contract and error review additions

Use `review-policy.md` for evidence/severity; access control is in `security.md`.

- **Mandatory:** the contract states what the server really sends. A response field that can be null is declared
  nullable (SV-020); a string limited to a set lists every value the server can send, through
  `@Schema(allowableValues)` (SV-085); a numeric field is not exported as a string (SV-021). Never edit
  api/openapi.json by hand.
- **Mandatory:** the contract declares `bearerAuth` for exactly the operations the security chain asks a sign-in for
  (SV-249; `OpenApiDeclarationsTest` is red otherwise). `OpenApiDeclarationConfig` writes it for every path outside
  `/api/v1/public/` and `/api/v1/auth/`, so a new controller adds no `@SecurityRequirement(name = "bearerAuth")`. An
  operation that needs a sign-in belongs outside these two prefixes: move its path, never open it in SecurityConfig to
  turn the test green. Only an operation its spec opens to visitors goes under a prefix, with its own line in
  SecurityConfig. A contract test of one operation expects `[{"bearerAuth":[]}]` for a staff or `/me` operation and no
  `security` for a public one, except under `/api/v1/auth/session/`: those declare `refreshCookie` themselves.
- **Mandatory:** a new domain or application exception gets the status and stable `code` the spec defines (usually a
  4xx; a temporary outage may be 503), in the module's exception handler, with a test on both. Unmapped, it falls to a
  catch-all: 500, or 404 for a BaseBusinessException under the global handler. A catch-all handler keeps the
  framework's own 4xx statuses and headers (405 `Allow`, 415 `Accept`). See `../docs/known-issues.md`, 2026-10-15 and
  2026-10-21.
- An error is answered in JSON whatever the `Accept` header says, and an operation without a form the caller accepts
  answers 406: `ErrorAnswerFormatConfig` and `NotAcceptableExceptionHandler` (app) do both for every module, so a module
  handler does nothing for either (`ErrorAnswerAcceptApiTest`). `AcceptHeaderFilter` (app) leaves type, character set and
  quality of the header, so a form never depends on another parameter.
- **Mandatory:** a request body is JSON and is read by a converter built from the application's JSON mapper.
  `JsonBodyConfig` (app) leaves out the converter a library adds for another format and refuses a form: both answer 415.
  A field the body does not declare is ignored and its value passed over (`UnknownFieldModule`), or refused at its name
  by a strict converter (`FAIL_ON_UNKNOWN_PROPERTIES` with `FAIL_ON_IGNORED_PROPERTIES`, set on a mapper made with
  `rebuild()`: a reader's own setting comes too late);
  `UnknownFieldTest` holds both for every body.
- **Mandatory:** the length of a list is checked before its elements. Every list in a request body, nested ones too, states
  its maximum as `@Size(max = n)` on the record component, with the number the brief, the spec or the domain gives. None
  given is a question for whoever decides the brief; a decided technical ceiling says so in a comment
  (`PropertyCreateRequest`). A number the domain also holds has a test that the two are equal.
  `ListLengthModule` (app) then reads the list up to its element n + 1, so a new body needs no code for it. The body
  carries `@Valid`, and so does each object on the way to the list; a body the domain checks instead has a test there for
  each list, like `ChecklistListLimitsTest`. A longer list answers the 400 of the module's validation with its length
  error; what follows its element n + 1 is not reported. Use `List`, not an array, a set or a map. `RequestListLengthTest`
  holds this for every controller. `@Size` on a list of a class that is read from storage with the application's mapper
  would shorten it: keep it on request records.

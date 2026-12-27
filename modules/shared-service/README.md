# shared-service

Shared kernel used by `app` and every domain module. Gradle path `:modules:shared-service`,
Java package `vn.sunvibe.shared` (name set by ADR-004).
No business entities and no repositories here.

## Packages (`vn.sunvibe.shared.*`)

| Package | Contents |
|---|---|
| `exception` | Base exceptions: `DomainException` (+ `BusinessRuleViolationException`, `ResourceNotFoundException`, `ValidationException`), `ApplicationException`, `BaseBusinessException`. Global HTTP mapping for `ApplicationException`, `ValidationException` and `BaseBusinessException` is in `vn.sunvibe.config.GlobalServerExceptionHandler` (`app`); module `*ExceptionHandler`s map the rest |
| `dto.response.error` | Shared error format: `ErrorResponse`, `BaseErrorModel`, `ValidationError` |
| `constant`, `constant.error` | `Status`, `SystemErrorMessage` string constants |
| `crypto` | `CryptoService` (field encryption + blind index), `AesGcmCryptoService` (AES-256-GCM, HMAC-SHA256; every stored value names its key, retired keys still read: `scripts/ops/README.md` section 15) |
| `generator.id` | `IdGenerator` with `SnowflakeIdGenerator`, `UlidGenerator`, `UuidGenerator` (`@Qualifier` `Snowflake`, `Ulid`, `Uuid`) |
| `logging` | `CorrelationId`, `RequestId`; `LogText` (cuts and cleans a value the client chose before it is logged) |
| `security` | `AuthenticatedUser` (caller's user id for any module) |
| `time` | `AppClock` (`currentUTC()` Instant; `currentLocalTime()` LocalDateTime in the JVM default zone) |
| `transaction` | `CommandTransaction` (one transaction of a command with a limit for each lock wait and for the whole, `app.command.*`), `LockWaitPort` with its PostgreSQL adapter, `ChangeInProgressException` (each module's handler answers 503 `CHANGE_IN_PROGRESS`) |

Tests: `src/test/java/vn/sunvibe/shared/crypto/AesGcmCryptoServiceTest`, `AesGcmCryptoServiceKeyRotationTest`.

Test fixtures: `src/testFixtures` holds helpers for the tests of the feature modules (`StoredColumns`); no main code
sees them.

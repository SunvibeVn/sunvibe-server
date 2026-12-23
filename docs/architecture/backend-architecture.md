# Backend architecture (sunvibe-server)

Moved from the former `CLAUDE.md` (2026-10-13). Per-layer rules with code examples:
[layer-guide.md](layer-guide.md). Cross-repo overview: `sunvibe-hub/docs/architecture.md`.

## Overview

This project follows a **Modular Monolith** architecture with **DDD + Hexagonal Architecture + CQRS** patterns.

- **Root module**: `app` (Spring Boot application, `vn.sunvibe.SunvibeServerApplication`, global `config/SecurityConfig`,
  and the transactional outbox of ADR-014 in `vn.sunvibe.outbox`, whose one table `outbox_events` has its migration in
  `app/src/main/resources/db/migration`)
- **Shared module**: `modules/shared-service`, package `vn.sunvibe.shared` (exceptions, error DTOs, crypto, ID generators, `AppClock`)
- **Domain modules**: `modules/<name>-service`. With code today: `auth-service`, `property-service`,
  `acquisition-service`, `survey-service`, `brokerage-service` (E05, from the unit eligibility read on),
  `listing-service` (E06, from the listing create on). Empty placeholder: `notification-service`.
- **Media library**: `modules/media-library`, package `vn.sunvibe.media` (ADR-013 decision 2): the stateless object
  store, scanner and processor clients, the generic media types and the JPEG check, used by `survey-service` and
  `listing-service` as a library. No `core` segment, no layers, no Spring state: each consumer builds its objects.

Each module should follow the same architectural principles described in this document.

## Architecture patterns

### 1. Domain-Driven Design (DDD)
- **Aggregate Root**: The main entity that controls access to related entities
- **Value Objects**: Immutable objects identified by their attributes, not by ID
- **Domain Repository Interfaces**: Abstract persistence contracts in the domain layer
- **Rich Domain Model**: Business logic resides in domain objects

### 2. Hexagonal Architecture (Ports & Adapters)
**Core Principle:** Dependency inversion - the domain layer is independent of infrastructure.

Layers (from inner to outer):
1. **Domain Layer** (Core) - Business logic, domain models, repository interfaces
2. **Application Layer** - Use cases, commands, application services
3. **Infrastructure Layer** - Repository implementations, external services, persistence
4. **Presentation Layer** - Controllers, DTOs, API endpoints

**Dependency Rule:** Outer layers depend on inner layers, never the reverse.

### 3. CQRS (Command Query Responsibility Segregation)
- **Commands**: Write operations (create, update, delete)
- **Queries**: Read operations (find, search, list)
- **Use Cases**: Interfaces representing business operations
- **Services**: Implementations of use cases

## Module structure

Every module follows this layout: `.claude/rules/naming-layout.md` holds the packages and class names, and
`NamingConventionArchTest` checks them. A module holds only the folders it needs; `<area>` folders are optional.

```
modules/{module-name}/src/main/java/vn/sunvibe/{module}/core/
├── application/          # Application Layer
│   ├── command/          # CQRS Commands (immutable records)
│   ├── query/            # CQRS read models
│   ├── usecase/          # Use case interfaces and the records and exceptions they publish
│   ├── service/          # Use case implementations and their collaborators
│   ├── exception/        # Application-specific exceptions
│   └── shared/           # Helpers shared inside the application layer
│       └── external/     # Ports to other modules and systems, with their records and exceptions
├── domain/               # Domain Layer (Core)
│   ├── model/
│   │   └── {concept}/    # Aggregate, entities, value objects, enums
│   ├── policy/
│   │   └── {concept}/    # Pure rules
│   ├── repository/       # Domain Repository Interfaces
│   └── exception/        # Domain exceptions
├── infrastructure/       # Infrastructure Layer
│   ├── persistence/
│   │   ├── adapter/      # Repository adapters (implement domain interfaces)
│   │   ├── repository/   # JPA repositories (low-level)
│   │   ├── entity/       # JPA entities
│   │   ├── mapper/       # Domain ↔ Entity mappers: auto/ (MapStruct), manual/
│   │   ├── converter/    # JPA AttributeConverter classes only
│   │   ├── json/         # Stored document (de)serialisation
│   │   ├── support/      # Small persistence helpers
│   │   └── migration/    # Code that Java Flyway migrations call
│   ├── scheduling/       # Scheduled triggers (*Job)
│   ├── config/           # Infrastructure configuration
│   ├── security/         # Security components
│   ├── media/            # Media client wiring (Media*Config), worker registration, spool; clients in modules/media-library
│   ├── json/             # JSON helpers outside persistence
│   ├── email/            # Email services
│   ├── sms/              # SMS services
│   └── audit/            # Audit logging
├── presentation/         # Presentation Layer
│   ├── controller/       # REST controllers
│   ├── dto/
│   │   ├── request/      # Request DTOs
│   │   └── response/     # Response DTOs
│   ├── converter/        # DTO ↔ Command/Domain converters
│   ├── resolver/         # The signed-in user as a viewer or actor
│   ├── exception/        # Presentation exception handlers
│   ├── config/           # Presentation configuration
│   ├── filter/           # Request filters
│   ├── validation/       # Custom validators
│   └── openapi/          # OpenAPI documentation
└── shared/               # Shared cross-cutting concerns
```

The media library has its own four packages (`naming-layout.md`, "The media library"):

```
modules/media-library/src/main/java/vn/sunvibe/media/
├── store/        # Object store interface, its implementations, their settings, client factory and exceptions
├── scan/         # Scanner interface, its implementations and exceptions, ScannerProbe
├── processor/    # Image processor interface, its isolated client and exceptions
└── common/       # Generic media types, the JPEG check, helpers of more than one package (ScanSamples, WriteDeadline)
```

## Dependency rules

```
Presentation  ──►  Application  ──►  Domain  ◄──  Infrastructure
(controllers,      (use cases,       (aggregates,   (adapters, JPA,
 DTOs, converters)  commands,         VOs, repo      entities, mappers)
                    services)         interfaces)
```

(The former CLAUDE.md drew Domain → Infrastructure; the text rules below are the intent.)

- Domain layer **MUST NOT** depend on any other layer
- Application layer depends only on Domain layer
- Infrastructure layer implements Domain layer interfaces
- Presentation layer depends on Application layer

Forbidden:
- ❌ Domain importing `infrastructure.*`, `presentation.*`, `application.*` (except shared types if absolutely necessary)
- ❌ Application importing `infrastructure.*`, `presentation.*`
- ❌ Presentation importing `infrastructure.*` (use application layer instead), or using a domain repository interface,
  a class that holds rules (`*Policy`, `*Rules`) or an aggregate (use a use case result). Domain enums, value records
  and exceptions are allowed wherever they sit, `domain.policy` and `domain.repository` included (`PageResult`). The
  exceptions are a named allowlist in `NamingConventionArchTest` (spec N-14);
  `.claude/rules/naming-layout.md` says when it may change.

### Between modules (ADR-009)
Full rule: `sunvibe-hub/docs/decisions/ADR-009-cross-module-ports.md`.
- The only Gradle edges are `feature -> :modules:shared-service`, `app -> any module` and, for the media library,
  `survey-service` and `listing-service` -> `:modules:media-library` -> `:modules:shared-service` (A003-1, A009-1);
  `shared-service` depends on no module (ADR-003). `./gradlew checkModuleBoundaries` (run by `check`, so by `build`
  and CI) fails on any other declared project dependency. Source imports are checked by the ArchUnit test
  `app/src/test/java/vn/sunvibe/architecture/ModuleBoundaryArchTest.java` (part of `test`, so of `build` and CI) on
  the compiled main classes of every module: feature cores `vn.sunvibe.<module>.core..` do not use each other;
  `vn.sunvibe.shared..` uses no other `vn.sunvibe` class, so not the library either; no feature or shared class uses
  an app class (`vn.sunvibe.config..`, `vn.sunvibe.integration..`, `vn.sunvibe.outbox..`, `SunvibeServerApplication`);
  `vn.sunvibe.integration..` uses
  only feature classes in `..core.application.usecase..` and
  `..core.application.shared.external..`; the media library `vn.sunvibe.media..` uses no feature, app or Spring
  class, and of the feature cores only survey's and listing's use it; every class lives in one of these packages;
  other app classes use no feature class except the named allowlist `SecurityConfig` -> `RoleName`,
  `JWTRequestFilter` (a new exception needs an ADR-009 change).
- The contract is checked the same way, in `test`: a filter in `app/src/test/java/vn/sunvibe/contract/` validates every
  `/api/**` answer of the API tests against `api/openapi.json`, and a fault fails the test class. Its exceptions are the
  four in `WireContract`; `app/build/reports/wire-contract/report.txt` shows what the tests reached (a CI artifact).
- A module that needs another module's data or action declares an outbound port in its own
  `core/application/shared/external/<topic>/`, typed in its own terms (no class of the other module).
- The provider exposes a published use case in `core/application/usecase/...` and keeps entities, repositories and
  infrastructure private.
- The adapter lives in `app`, package `vn.sunvibe.integration`, named `<Provider><Topic>Adapter`
  (e.g. `AuthUserDirectoryAdapter`). It only translates and forwards, and has a unit test in `app`.
- Authorization stays with the consumer's endpoint. A published use case states which already-authorized operation
  may call it, and the adapter must not expose it over HTTP.
- A contract every module needs and that holds no business rule (e.g. `AuthenticatedUser`) may live in `shared-service`.
- Reactions after commit or in another module's transaction use events/outbox, not ports: a feature appends through
  `EventOutboxPort` (`vn.sunvibe.shared.outbox`), see "Outbox (ADR-014)" below.

### Outbox (ADR-014)
Full rule: `sunvibe-hub/docs/decisions/ADR-014-transactional-outbox.md`. Built with its first producer, E05
(brokerage-agreement, slice E05-S5b).
- Contract in `shared-service`, package `vn.sunvibe.shared.outbox`: the port `EventOutboxPort`, the envelope
  `OutboxEvent` and one factory per event type (`UnitAdvertisingChangedEvent`: type `brokerage.unit-advertising-changed`,
  the unit id only). No repository there (ADR-004).
- A feature appends only through `EventOutboxPort`, inside its own `@Transactional` command, after its checks: the rows
  commit or roll back with the change; an append without a read-write transaction is refused.
- Payload rule: the subscription list declares each type's exact keys, from a closed list of identifiers of aggregates
  that name no person (today `unitId` only, held by `OutboxSubscriptionsTest`); values are identifiers or codes, never
  free text.
- The table `outbox_events` (one row per event and subscribed consumer, none without a subscriber) and everything else
  live in `app`, one flat package `vn.sunvibe.outbox`: the adapter `EventOutboxAdapter`, the static
  `OutboxSubscriptions`, the worker `OutboxWorker` with its native SQL `OutboxSql`, the jobs `OutboxDeliveryJob`,
  `OutboxCleanupJob` and `OutboxStatusJob` on the outbox's own threads (`OutboxScheduling`, no scheduler or executor
  bean), and `OutboxConfig` (`app.outbox.*` keys; the worker is off in the test profile).
- Delivery is at least once and may come out of order, to consumers that are idempotent and read the current state.
  A consumer implements `OutboxConsumer` as an adapter in `vn.sunvibe.integration` that calls the consuming module's
  published use case (ADR-009); each consumer runs on its own threads, so one consumer never delays another.
- Failures retry with backoff, then go `DEAD`; fixed-code log lines (`OUTBOX_*`) and the `OUTBOX_STATUS` counts alert
  operations; `scripts/ops/README.md` section 11 requeues `DEAD` rows.
- `ModuleBoundaryArchTest` lists `vn.sunvibe.outbox..` among the checked packages and the app packages no feature or
  shared class may use; like any app class outside `vn.sunvibe.integration`, it uses no feature class.

## Example flow: create entity

1. Controller receives HTTP request
2. RequestConverter converts Request DTO → Command
3. Service (UseCase implementation) executes Command
4. Service creates Domain object via factory method: `Aggregate.create()`
5. Service calls `Repository.save(domain)`
6. RepositoryAdapter converts Domain → Entity via `mapper.toEntity()`
7. JpaRepository saves Entity to database
8. ResponseConverter converts result → Response DTO
9. Controller returns HTTP response

## Module creation checklist

1. **Package structure** follows the standard layout
2. **Domain layer** has no external dependencies
3. **Repository interfaces** are in domain layer
4. **Repository implementations** are in infrastructure layer
5. **Use case interfaces** are in application layer
6. **Service implementations** are in application layer
7. **Controllers** use use cases, not repositories directly
8. **DTOs** are in presentation layer
9. **Mappers** use factory methods, not reflection
10. **No circular dependencies** between layers
11. Register the module in `settings.gradle.kts` and as a dependency of `app/build.gradle.kts`
12. **Depends only on `:modules:shared-service`** (survey-service and listing-service also on the media library
    `:modules:media-library`, ADR-013 decision 2); calls to other modules go through a port and an adapter in `app` (ADR-009)

## Summary

- **Separation of concerns**: Each layer has a clear responsibility
- **Testability**: Domain logic can be tested without infrastructure
- **Maintainability**: Changes in infrastructure don't affect domain logic
- **Scalability**: Easy to extract modules to microservices if needed
- **Consistency**: All modules follow the same structure

When in doubt, remember: **Domain is king** - keep it pure, independent, and rich with business logic.

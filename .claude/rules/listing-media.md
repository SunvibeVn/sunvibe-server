---
paths:
  - "modules/media-library/**"
  - "**/src/*/java/**/media/**"
  - "**/src/main/java/**/*Media*.java"
  - "modules/listing-service/src/*/java/**/*Photo*.java"
  - "app/src/test/java/**/architecture/ModuleBoundaryArchTest.java"
  - "settings.gradle.kts"
  - "build.gradle.kts"
  - "app/build.gradle.kts"
  - "modules/listing-service/build.gradle.kts"
  - "modules/survey-service/build.gradle.kts"
---
# Listing media and the media library

Sources: Accepted ADR-013 (`../docs/decisions/ADR-013-public-listing-media.md`) with its "Amendment 2026-12-22"
(D13-7), which replaces parts of decisions 2, 4, 5, 7 and 8; the amendments of 2026-11-14 to
ADR-003 (A003-1) and ADR-009 (A009-1), and ADR-011 (`../docs/decisions/ADR-011-private-survey-media.md`). The ADRs
decide; this file says where the code goes and what a reviewer checks, and does not replace them: read the ADR
decision named before writing the code it governs. When this file was written (2026-11-30) neither the library nor
listing media existed in the code.

## Where the library lives

- Folder `modules/media-library`, Gradle path `:modules:media-library`, root package `vn.sunvibe.media`. No `core`
  segment: `vn.sunvibe.*.core..` is what `ModuleBoundaryArchTest` treats as a feature module. Packages:
  `naming-layout.md`, "The media library".
- Registering the module (`settings.gradle.kts`, the build files, `checkModuleBoundaries` in the root
  `build.gradle.kts`) is a change of its own that the owner merges into `main`
  (`../docs/setup/prompts/2026-11-29-server-media-library-build.md`). **Mandatory:** work that needs the module and
  finds it not registered stops and reports it; it does not edit build files itself (the session that prepares the
  owner's build change follows that prompt).

## What the library may hold (ADR-013 decision 2, A003-1, A009-1)

- **Mandatory:** the object store, scanner and processor clients with their interfaces (`MediaObjectStore`,
  `MalwareScanner`, `ImageNormalizer`, and the public store of ADR-013's amendment, point 6), the generic media types
  they use, the JPEG check and the helpers these need.
  No table, migration, repository, job or business rule.
- **Mandatory:** no Spring state of its own: no bean or component annotation, no `@Configuration`, scheduled method
  or configuration property. Each consumer builds the objects in its own configuration and passes the settings in;
  the library reads no property, environment variable or secret.
- **Mandatory:** its only project dependency is `:modules:shared-service`, and outside tests its own build file adds
  only the AWS SDK. It may use the libraries the root build gives every module (`ulid-creator`, for example), under
  the line above. It uses no feature class and no `app` class, and `shared-service` never uses it.
- **Mandatory:** of the feature modules only survey-service and listing-service depend on it; `app` does too, as it
  may on any module. They use its interfaces as a third-party library's: these are not ports, and calls between
  feature modules stay ports with adapters in `app` (ADR-009). A reviewer holds the two-module limit where the build
  check allows more.
- **Mandatory:** the change that adds the first library class also teaches `ModuleBoundaryArchTest` the package: it
  counts as checked, feature cores may use its classes, it may not use a feature or `app` class, and
  `shared-service` may not use it. No existing rule of the test is weakened.

## The move out of survey-service (ADR-013 decision 2)

- **Mandatory:** code only, with no migration and no behaviour change, in its own commit before any listing media
  code. Survey's media tests are the pin tests (`../docs/setup/AI_FLOW.md` section 16) and stay unchanged (ADR-013
  decision 2, A003-1): no input or assertion changes, only the package and import lines the move forces. The same
  change updates the module tree of `docs/architecture/backend-architecture.md`. The move is `Implementer: high` and
  needs a security review.
- **Mandatory:** a moved class keeps its name. Its body changes only where the move forces it, without changing
  behaviour: package and import lines, a visibility modifier a new package boundary needs, a dependency on a survey
  type that has to be cut. The plan lists each as a compile-forced edit.
- **Mandatory:** what carries survey meaning or reads survey configuration stays in survey: its tables, jobs, buckets,
  tokens, health row and Spring wiring. Where a class that moves depends on such a type, the plan says how the
  dependency is cut. Two found on 2026-11-30, there may be more: `ImageNormalizer` and `IsolatedProcessorClient` use
  `MediaStatusReason`, which also holds survey's lifecycle reasons; `ClamAvScanner` shares the package-private
  `ScannerProbe` with `StubMalwareScanner`, which takes survey's `MediaClock`.
- **Mandatory:** a cut leaves the tests as the first line says. `IsolatedProcessorClientTest` and `ProcessorCorpusTest`
  assert `NormalizeResult.Rejected(MediaStatusReason.…)`, so the reason type the library's `Rejected` carries keeps
  that name and those constants, in `vn.sunvibe.media.common` (survey keeps its own meanings and maps them), unless
  the plan finds another cut that changes no input or assertion. If there is none, stop and report it.
- The AWS SDK lines of survey's build file leave only through another build change of the owner: report the lines
  survey no longer uses.

## Each consumer keeps its own data (ADR-013 decision 2)

- **Mandatory:** survey and listing each own their media tables, job table (claim, lease, fencing token, fairness per
  uploader), buckets, R2 tokens, probes and health row, and pause only their own intake.
- **Mandatory:** the listing token reads and writes the listing's private buckets only; a separate publish token, R2
  "Object Read & Write" on the public bucket only, puts, deletes and lists there. No credential reaches both sides, so
  the public copy is never a `CopyObject`. A job takes its bucket and token from the consumer fixed when it was queued,
  never from a bucket or key stored in the job. A test proves a listing job cannot reach a survey bucket.
- **Mandatory** (decision 2, "Processing and scanning"; a change here needs a security review): listing has its own
  processor instance (supervisor, internal network, memory limit) with its own slot uid range, set by a new supervisor
  setting whose default keeps survey's instance unchanged; a deployment check proves the ranges do not overlap, and
  `PROTOCOL.md` and the compose files change with it. `clamd` is shared: its `MaxThreads` is the sum of every
  consumer's scan concurrency plus one probe per consumer.

## Listing uploads and public copies (ADR-013 decisions 1, 3, 4, 5, 7)

- **Mandatory:** only the Sale in charge of the listing uploads (listing BR-16; ADR-013, "What a security reviewer
  must look at"), for a listing revision, and only inside the unit's current photo consent (checked at upload and on
  every read, per space label). A survey photo is never copied, chosen or re-uploaded into a listing.
- **Mandatory:** an upload is refused when its bytes are identical to the source or a variant of any survey photo
  (asked through a published yes-or-no use case of survey) or to a photo of a listing of another property.
- **Mandatory:** every file goes through the listing's quarantine, the scan and the isolated processor, which drops
  all metadata. A draft or a revision pending review is never public.
- **Mandatory:** a public copy exists only while its photo is shown, under a fresh random id of at least 128 bits for
  each copy attempt, never the media id or a ULID; keys name no listing, unit, person or place.
- **Mandatory** (amendment, points 1 and 2): the outbox consumer makes no store call for a copy: under the listing's row
  lock it records the attempts that are due and marks removals. A leased worker of listing-service reads PREVIEW and
  THUMBNAIL from the private media bucket (never FULL, never the quarantine), checks size and SHA-256 of both against
  their rows, and only then puts them create-only, checking its lease right before each put. A copy goes live by one
  guarded update in the transaction that inserts the image row (still "being copied", the caller's fencing token, a
  lease that has not ended, the photo still shown), under the listing's row lock and, taken after it, the `FOR SHARE`
  read of the agreement; the same transaction appends the listing's change event. There is no separate check after
  writing. A lost attempt is never resumed: its keys are removed and the next one takes a new id.
- **Mandatory** (decision 7; amendment, point 3): the outbox consumer (ADR-014) deletes and purges a **live** copy. The
  worker deletes and purges an attempt that never went live, at once and a second time after the end of its lease plus
  the put deadline and a fixed margin, as due work on the attempt's own record. Both retry without a limit and alert on
  the first failure. The hourly sweep lists first, reads the records after, and spares only a live copy or one being
  copied under a valid lease; it moves a lapsed attempt's record to "being removed" by a guarded update and commits
  before it deletes and purges.
- **Mandatory** (amendment, point 6): the public store is a type of its own in the library, not a `MediaObjectStore`,
  with no quarantine and no health probe that writes objects. It is given out as three narrow views: put for the copy
  worker, delete for the removals, list and delete for the sweep. No other component holds any of them; upload and
  processing code cannot be given one.
- **Mandatory** (amendment, point 7): photo publication has its own switch, off by default. Off means no photo is shown:
  no attempt starts and every live copy is marked for removal. Removals, the sweep and their alerts run whenever a
  public store is configured, whatever the switch says. Start-up refuses the configurations point 7 lists.
- **Mandatory** (amendment, point 2): an alert or log about a copy carries the photo's id and a fixed code, never a key,
  bucket or hash.
- **Mandatory:** the public bucket answers only through its custom domain. A local public store exists only
  in the dev, test and lan profiles, behind the same profile guard as ADR-011's local store.

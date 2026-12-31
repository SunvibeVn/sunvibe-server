# Operations runbook

Sections A to E are for the operator of the first production start and of each switch after it, in the order they are
done. Section 7 holds the checks of single deployments, 8 to 14, 17 and 18 the parts A to E link to. Sections 1 to 6 are operations
on survey photos (survey-media spec A-23, A-24, A-29, 9.4): every step of theirs goes through the API or a configuration
switch; direct SQL on the hold columns is not the procedure (spec A-29).

## A. The first production start

**Who and when.** The start, each switch and each release into production are the owner's decision. The operator starts
a step on the owner's dated word and records the date, the commit, the result of each check and who did it, never a
value of a setting or a person's data. A failed check is a stop, not a line to come back to.

**What is proven.** The query files ran on throw-away PostgreSQL 17.6 databases with the real migrations and made-up
rows (2026-12-22). No step here has run on a production host: there is none yet. Text marked *not run* is read from code
or documents.

**Two forms used below.** A query file is run with `q`, one of the two definitions below; every file A to E name only
reads, in a `READ ONLY` transaction. **Read the third column:** only `first-start-check` and `property-intake-preflight`
end with an error on a STOP, the others print it and exit 0. The connection is in `~/.pg_service.conf`, the password in
`~/.pgpass` (mode 600), never on a command line. Over a network the connection checks the server: `sslmode=verify-full`
and the CA, in the service file and in `DB_URL` alike. Give `q` a service whose role can only read, and section 13
another one; in the compose form it is the owner of the database, so type nothing else there.

```bash
q() { psql "service=<name>" -X -f "scripts/ops/$1"; }                         # either: a database over the network
q() { sudo docker compose -f <compose-file> --env-file <env-file> exec -T postgres \
  sh -c 'psql -X -U "$POSTGRES_USER" -d "$POSTGRES_DB" -f -' < "scripts/ops/$1"; }   # or: PostgreSQL in the compose file
```

A switch is a variable in the environment of the API, read once at start-up: set it, restart the instance, then check
what the API answers. The file says what was asked for, not what runs; never read it back with `docker inspect` or
`env`, which print the secrets too (section 10). **One API instance, always**: rate limits hold for one only (SV-017),
and two instances must never share an `ID_GENERATOR_NODE_ID` (0 to 31, 1 when it is not set; SV-100): nothing is sure to
notice when they do. So a restart is a short outage, and an old and a new version never run together.

### A1. Before the day

Each line has to be true, with its evidence in the record:

1. **Sign-up can be closed, and what people agree to can be read.** The order below is HO-9 of the auth-email-access
   hardening spec. It needs the releases W22 and W22c (the sign-up switch, SV-140; separate mail budgets, SV-139), its
   HO-1 to HO-8 done, and the Terms and Privacy pages public in their approved version (SV-138). None of that is there
   yet: from the moment the API answers at its public address, anybody can register. **Until it is, this path stops
   here.**
2. The host, the database and the web plan are chosen, and the person who gets the alerts has received a trial one
   (SV-221).
3. A backup runs on a schedule and one of its dumps was restored on this host (sections 10 and 14). A copy of the env
   file's keys lies apart from the host and from the dumps: without them the stored ID card numbers are lost.
4. The image is built from the commit to release, which is on `main` with green CI, and passed its check (section 12).
5. The settings are in the secret store. The API needs `SPRING_PROFILES_ACTIVE=prod` alone (one of `dev`, `test`, `lan`
   beside it stops the start-up), `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` (the address and the user, unset,
   fall back to a local database), `JWT_SECRET`, `AUTH_OTP_HASH_KEY`, `ID_CARD_CRYPTO_KEY`,
   `ID_CARD_CRYPTO_INDEX_KEY`, `ACQUISITION_HASH_KEY`, and the mail values of section 9. Every key is made for
   production and for one variable; none comes from a test environment. The start-up refuses a missing one, one that this
   repository holds for development and one value in two of the variables that table names (section 9, "The start-up
   stops on").
6. The proxy in front of the API replaces the client's `X-Forwarded-*` headers, and the API trusts that one address:
   `SERVER_FORWARD_HEADERS_STRATEGY=native` and `SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES` (section 10 "Shape"; SV-016).
   It also limits the time a request body may take and the requests of one address (SV-070, owner 2026-11-03): a body
   sent a byte a second is cut off by the proxy.
7. Every switch is off, written out rather than left to its default:

   | Switch | Value on the first day | Shipped default | Turned on by |
   |---|---|---|---|
   | `APP_SURVEY_MEDIA_UPLOADENABLED`, `APP_SURVEY_MEDIA_PROCESSINGENABLED` | `false` | `false` in `prod` | B1 |
   | `APP_SURVEY_CHECKLIST_SUBMISSIONENABLED` | `false` | `false` | B2 |
   | `AUTH_EMAIL_REGISTRATION_ENABLED` (hardening spec, from W22) | `false` | `false` | step 10 of A2, then A3 |
   | `PROPERTY_INTAKE_ENABLED` | `false` | `false` | C |
   | `PROPERTY_INTAKE_PAPER_PATH_ENABLED` | `false` | `false` | the owner, C4 |
   | `PROPERTY_DIRECT_CREATE_ENABLED` | `false` | `true` in releases before server PR #160 | nobody: the old way in (SV-217) |
   | `LISTING_PUBLIC_READ_ENABLED` | `false` | `false` | D |
   | `LISTING_PAGE_SIGNAL_WEB_URL`, `LISTING_PAGE_SIGNAL_KEY_ID`, `LISTING_PAGE_SIGNAL_PRIVATE_KEY` (releases with E07-S4) | empty, all three | empty | 17, before D |
   | `APP_LISTING_MEDIA_UPLOADENABLED`, `APP_LISTING_MEDIA_PROCESSINGENABLED` (releases with E06-S12) | `false` | `false` | E |
   | `LISTING_PUBLIC_MEDIA_PUBLICATION_ENABLED` (releases with E06-S14) | `false` | `false` | E2 |
   | `AUTH_PHONE_MODE`; `SMS_PROVIDER` | `off`; `none` | `off`; `none` | the owner; no section here |
   | `ACQUISITION_OWNER_INTAKE_ENABLED` | `false` | `false` | the owner, after the legal review of its consent text (acquisition-owner-intake BR-15) and SV-016; no section yet |
   | `BROKERAGE_OWNER_SENDING_ENABLED` | `false` | `false` | the owner, after the legal evidence gap SV-180; no section yet |
   | `ACQUISITION_WORK_NOTICE_ENABLED` | `false` | `false` | step 5 of section 9 |

   `AUTH_TERMS_ALLOW_DRAFT` and the web app's `NEXT_PUBLIC_AUTH_ALLOW_DRAFT_LEGAL` are never set in production.
8. The owner has read the twenty-two migrations of the landlord record (C3 names them) and the record holds the date: that
   read is due before the first real data (SV-353). `V202612301900` was pushed on the read of the hub session, to which the
   owner left that decision (2026-12-30); the owner's own read of it is still due here.
9. **PostgreSQL logs an error with its message alone.** `docker/test-env/compose.yaml` starts it with
   `log_error_verbosity=terse`, `log_min_error_statement=panic` and `log_parameter_max_length_on_error=0`: no detail line,
   statement or parameter. A database run elsewhere gets the same three for the whole server, logs to stderr only (`terse`
   does not apply to the CSV and JSON formats), and logs no statement for another reason: no duration, no sample, no
   level below `warning`, no library that logs statements, such as `auto_explain` and `pgaudit`. The check, as the
   administrator of the database:

   ```sql
   SELECT name || '=' || setting FROM pg_settings WHERE name IN ('log_destination', 'log_error_verbosity',
     'log_min_duration_sample', 'log_min_duration_statement', 'log_min_error_statement', 'log_min_messages',
     'log_parameter_max_length_on_error', 'log_statement', 'log_transaction_sample_rate') ORDER BY name;
   -- log_destination=stderr
   -- log_error_verbosity=terse
   -- log_min_duration_sample=-1
   -- log_min_duration_statement=-1
   -- log_min_error_statement=panic
   -- log_min_messages=warning
   -- log_parameter_max_length_on_error=0
   -- log_statement=none
   -- log_transaction_sample_rate=0
   SELECT setdatabase, setrole::regrole, setconfig FROM pg_db_role_setting
     WHERE setconfig::text ~ 'log_|auto_explain|pgaudit|preload_libraries';
   -- no row: a setting of one role or one database wins over the server's
   SELECT current_setting('shared_preload_libraries'), current_setting('session_preload_libraries'),
     current_setting('local_preload_libraries');
   -- no library that logs statements; "permission denied" is no answer, ask as a role that may read them
   ```

   The message itself can still quote an input it cannot read (a value of the wrong type, a statement that does not
   parse); no setting removes that. So this log is for operators only and is not copied into a ticket.

   The price: no statement stands beside an error, a deadlock does not name its statements, and a refused login does not
   name its line of `pg_hba.conf`. The time of an error leads to the line of the API's log, which carries the correlation
   id; on the compose stack PostgreSQL writes UTC and the API Vietnam time, 7 hours later.

   A running server takes the three with a reload when they stand in its configuration (`ALTER SYSTEM SET ...`, then
   `SELECT pg_reload_conf();`), open connections included; the ones of the compose file are on the command line, so they
   need a new container.

### A2. The day

1. **The database is new and empty**: `SELECT count(*) FROM pg_tables WHERE schemaname = 'public';` answers 0. Otherwise
   this is no first start: do the deploy checks of section 7, and those of C1, C3 and section 8 when the history ends
   before their migrations.
2. Start one instance. Flyway runs every migration before the API answers; the files themselves took 1 second on an
   empty throw-away database (133 files, 2026-12-22). A failed file rolls back and the start ends with its name in the
   log: fix the cause and start again. On a database that holds nothing yet, a new empty one is the simplest way back.
3. `GET /actuator/health` answers 200 with `{"status":"UP"}` and nothing else, and `GET /api/v1/public/provinces` answers
   200 with a list. "The health check" in section 12 says what a host's check may conclude from the first.
4. **What is closed answers closed**, asked from outside: `GET /api/v1/public/listings` 404,
   `POST /api/v1/public/owner-intake-requests` 404, `GET /v3/api-docs` not 200, and a well-formed
   `POST /api/v1/auth/registration/email/send-code` 403 `REGISTRATION_CLOSED` (a 400, 429 or 503 says nothing about the
   switch). The start-up log names `prod` as the only active profile.
5. `q first-start-check.sql` exits 0, and the five lines `first start: 0` say 0. `migrations_applied` and
   `last_migration` are the number of lines and the last line of this list, made in a checkout of the released commit (a
   Java migration missing from the image is skipped without a word). Keep the output: it holds the migration times.

   ```bash
   git ls-tree -r --name-only <commit> -- modules app \
     | grep -E 'src/main/(resources|java)/db/migration/V[0-9]{12}__' | sed 's#.*/##' | sort
   ```

6. From another network: only the proxy's ports connect, not the API's and not PostgreSQL's.
7. **Two clients have two rate limits, and nobody picks their own.** From one address repeat a failed sign-in without a
   pause, for an email that has no account, each time with another made-up `X-Forwarded-For`. It must reach a 429 of the
   API, whose body holds the code `RATE_LIMITED` (one without it is the proxy's own limit and proves nothing: slow down
   until the proxy lets the calls through, but stay faster than one every 6 seconds); let it run on. Meanwhile send five
   from a second address, on another network and for another email: all five get 401. The limit refills every 6 seconds,
   so a second client that is tried later, or once, proves nothing. No 429 at all: clients choose their address. A 429
   for the second client: everybody shares one bucket. Then three calls of `GET /api/v1/public/provinces`, each of which
   must get 403, as in check (c) of `scripts/ops/test-env/smoke.sh`: `Origin: https://<api host>:9999` with
   `X-Forwarded-Port: 9999`; `Origin: http://<api host>` with `X-Forwarded-Proto: http`;
   `Origin: https://<a host that is not allowed>` with `X-Forwarded-Host: <that host>`. Any other result: stop, and
   correct line 6 of A1.
8. Take a backup now and run its check (section 10): this empty one proves the schedule and the alert, not the data.
9. The web app gets the API's address and is deployed again; its version and the API's are the pair that was tested.
10. **The sign-up window**, at most 30 minutes, named by the owner. Before it: the written list of the people who sign
    up in it: the owner's own account and, if the owner agrees, the staff (HO-9 names the owner's account only, so their
    dated answer comes before the day). Without the staff the path stops after step 11 until the owner names a second
    window under the same rules. Sign-up on, restart; they sign up; the mail smoke test of section 9 on the owner's
    account; sign-up off, restart; well-formed send-code, verify-code and complete calls each answer 403
    `REGISTRATION_CLOSED`; a hidden form closes nothing. Strangers can register meanwhile, without a staff role.
11. The first administrator (section 13). That account grants `ADMIN` alone, and an `ADMIN` grants the other roles: only
    to accounts on the list, each confirmed by voice.
12. `POST /api/v1/properties` with a staff token answers 404 (the old way in is closed). Staff sign in on the real web
    address, are still signed in after a reload and after 16 minutes (the cookie, HTTPS and the canonical host, SV-024),
    and open the workspace. Then the switches: **B1, B2, A3, C, D, E**, one at a time, each on its own day, the next one
    only when the checks of the last one held.

**Going back.** Before step 10 there is nothing to lose: stop the API and give it a new empty database. From the first
account on, the way back is a corrected release (forward), or a restore, which loses everything written after the backup
(section 10). An older image runs on the newer schema only above every floor: those of B1 to E and section 7, and from
the first start on never below W19 (auth-email-access spec 7.5), whose older code writes accounts without the keys that
keep one number to one account. For agreements section 7 holds the floor of E05-S11 ("Agreements before a rollback below
E05-S11"), the check of E05-S9b ("The photo permission before a rollback below E05-S9b") and the floor of E05-S12
("Agreements of a landlord record before a rollback below E05-S12"): ask before a rollback below any other of their
slices. **Switch off, stop every instance, then read the floor numbers**; a number read while the API
runs does not count.

**Cannot be undone:** a mail that was sent; what a person saw while a switch was on; a floor once it is passed.

### A3. Public sign-up on and off (SV-138, SV-139, SV-140)

**Conditions.** Line 1 of A1 holds and A2 is done. The mail budgets are sized for the expected peak (HO-6), and somebody
gets the alert when a recovery mail is refused.

**Command** (names of the hardening spec, not in a release yet). `AUTH_EMAIL_REGISTRATION_ENABLED=true` in the API,
restart; then build and deploy the web app with `NEXT_PUBLIC_AUTH_SIGNUP_OPEN=true`.

**Check.** A new person reads both pages from the form, signs up and signs in; a password recovery mail still arrives.

**Go back.** The API's switch first, then the web app's; the three calls of step 10 answer 403 `REGISTRATION_CLOSED`
again. **Cannot be undone:** the accounts made, and what their holders agreed to.

## B. Survey

### B1. Survey photos on (SV-069)

**Conditions** (survey-media spec 9.4):

- The buckets are private: no public URL, custom domain, CORS rule or bucket lock; the quarantine expires by itself; the
  token is limited to them, has an end date and stands only in the environment.
- The workflow `R2 contract` passed against test buckets of the same provider (it runs by hand).
- The release pins ClamAV 1.5.5 or later (SV-392; `main` does not on 2026-12-22), and `clamd --version` on the host says
  so. The images of `clamd` and the processor are scanned for known holes, with a time to patch the owner has set.
- `clamd` with fresh signatures and the processor run beside the API as `docker/clamav` and `docker/media-processor`
  define them, and the clamd check of section 7 holds on this host.
- The spool folder is a mount on tmpfs or on a volume outside backups, and `APP_SURVEY_MEDIA_SPOOLDIR` names it. Unset,
  raw photos go to the temporary folder of the container without a warning. The proxy passes a body of 20 MB and does
  not write it to disk.
- The disk of the spool folder holds at least `bodies.per-instance` x 20 MiB for each instance that keeps its bodies on
  it: 320 MiB with the default of 16 (SV-415). At a start with uploads on, a smaller disk gives one warning, "The survey
  media spool disk holds", with both numbers, and the API starts all the same: enlarge the disk, or lower
  `APP_SURVEY_MEDIA_BODIES_PERINSTANCE`, but keep it well above `bodies.per-user` (3), or one person can take every
  place. A tmpfs is memory of the container of the API: raise its memory limit by as much. The check knows neither the
  free space nor the other instances, and a size it cannot read is only noted ("is not known").
- The owner has settled the open lines of SV-069, the paging of the lead history (SV-055) among them.
- The incident order of section 1 has a named person.

**Command.** The adapters first, uploads last: `APP_SURVEY_MEDIA_STORE=s3` with `_S3_ENDPOINT` (https),
`_S3_QUARANTINEBUCKET`, `_S3_MEDIABUCKET` and `SURVEY_MEDIA_S3_ACCESS_KEY_ID`, `SURVEY_MEDIA_S3_SECRET_ACCESS_KEY`;
`APP_SURVEY_MEDIA_SPOOLDIR`; `APP_SURVEY_MEDIA_SCANNER=clamav` with `_CLAMAV_HOST`;
`APP_SURVEY_MEDIA_PROCESSOR_KIND=isolated` with `_PROCESSOR_HOST`, `_PROCESSOR_PORT` and `_PROCESSOR_VERSION` (the
digest of the image); `APP_SURVEY_MEDIA_PROCESSINGENABLED=true`. Restart, check, then
`APP_SURVEY_MEDIA_UPLOADENABLED=true` and restart again. With one adapter missing the API does not start and names the
property.

**Check.** The start-up log has neither "The survey media spool disk holds" nor "The size of the survey media spool disk
is not known"; with the second, compare the size by hand (`df -h`). `q survey-media-status.sql`: `intake|open` within
some minutes, both times minutes old, no open incident. A staff member uploads one photo to a checklist: it becomes
ready, and `photos_on_their_way` falls back to 0. A request for one stored object without a key is refused by the store.

**Go back.** `APP_SURVEY_MEDIA_UPLOADENABLED=false` and restart: no new photo; reading, removal and clean-up go on, so
leave the adapters as they are. To hide every photo: section 3. **Cannot be undone:** once `photos_received_ever` or
`photo_history_rows` is above 0, no server older than the photo slice runs on this database again: it cannot read those
rows, and it would not delete a photo on time. With both 0, a rollback still waits until uploads are off,
`photos_on_their_way`, `pending_jobs` and `open_incidents` are 0, `last_sweep_ok_at` is later than that restart, and the
quarantine bucket holds nothing outside `quarantine/health/` (survey-media spec 7.4).

### B2. Checklist submission and review on (SV-090)

**Conditions.** B1 holds and photos are served: a submission needs uploads, a decision needs reading. The web app of the
same release is deployed. On a database that was migrated step by step, the two deploys of section 7 ("The checklist
review deploy", "The requalification deploy") were done with **every old instance stopped**.
`q checklist-review-status.sql`: each line with `STOP unless 0` says 0. Its last lines are the migration times SV-090 asks
for: keep them.

**Command.** `APP_SURVEY_CHECKLIST_SUBMISSIONENABLED=true`, restart.

**Check.** One checklist is submitted and `waiting_for_review` goes up by one; a second person decides it.

**Go back.** `false` and restart: nobody can submit; what was submitted stays and can still be decided. **Cannot be
undone:** after the first submission or QUALIFIED lead no older server can read the data, so a fault is fixed forward.
Before any rollback `submitted_checklists`, `qualified_leads` and `requalification_marks` must all be 0.

## C. Inventory intake on (SV-160)

### C1. Only for a database that already holds properties, before `V202611061000` to `V202611061015`

A first start on an empty database skips C1: its index files meet no row. Otherwise:

1. **Stop every old API instance**, in a quiet window. `V202611061002` builds a plain unique index, and writes to
   `units` wait while it does.
2. `q property-intake-preflight.sql` exits 0. A hit that stops the deploy is taken to the owner with the rows it lists;
   there is no repair script. Read every line `wards_not_in_catalog`: the API compares names without case, accents and
   punctuation, so such a difference is harmless. Any other is a hit, a prefix such as `Phường` or `P.` too: the
   duplicate check would miss that property. Take those to the owner as well. Above 100,000 rows the index files cannot
   be replaced any more (they are committed), and the only way left is the plain build with the server stopped: the
   owner decides.
3. Start the new instance. A failed file rolls back, and a restart tries it again. When the same file fails twice, stop,
   run the preflight again and take its rows to the owner.

### C2. The switch

**Conditions** (property-create intake spec 9, T-1 to T-8):

- B1 and B2 are on. Owners can sign up and confirm: section 8 done where it applies, A3 done, step 7 of A2 passed.
- The rules for keeping and deleting owner proofs, requests, cases and logs are in force, and something deletes the
  snapshots of expired requests, which no release does yet (SV-012, SV-013, SV-117), and the managers who check an owner
  have the call script.
- `q property-intake-status.sql`: every line `STOP unless 0` says 0, and `properties_without_ward_code` is at most
  10,000. Above that an index comes first. Run this script again once a month while the switch is on.
- T-6: the case page shows the places at which a home was surveyed.
- T-7: the decision of the owner that the hub spec names is recorded; the hub session confirms it before the switch goes on.
- T-8: at least one person with SALES_MANAGER or ADMIN works no lead and makes no survey. Once a month that person looks at
  the list of open cases: a case older than a week waits for them. `cases_open` can be higher than the list, because it also
  counts cases that ended and are stored as closed only by the next command.

**Command.** Together: `PROPERTY_INTAKE_ENABLED=true` and `PROPERTY_DIRECT_CREATE_ENABLED=false`, restart. With both on
the API does not start (`cannot both be on`).

**Check.** `POST /api/v1/properties` with a staff token answers 404. A staff member opens the intake of a QUALIFIED
lead.

**In the log.** `CASE_SIDE_MISSING` (WARN) comes with a list of duplicate cases: a case with an incomplete side is left out of
the list, because the home it names has no row in `properties` any more. Or a survey of a side has no answer about who made
it: nobody can rule on that case until survey-service answers again; restore the survey row from the backup, not the home.
The case cannot be opened, decided or answered. The line
has the count for the status that was asked for and the ids of the first 20 cases. The application deletes no home, so find
out who did it by hand. The intake of such a case can wait until the row is back: restore the home from a backup, leave the
case.

**Go back.** An older server first needs the count of C4, "Before an older server". `PROPERTY_INTAKE_ENABLED=false` and
restart; leave direct create `false`. Every path of the intake then
answers 404, for staff and for owners with an open request, except one: staff can still read and record what a landlord
withdraws (`landlord-withdrawals`). Nothing is deleted, and `intakes_open` counts what waits. A
request keeps its end date meanwhile. **Cannot be undone:** with `intakes` above 0 no server older than the intake runs
on this database again. Fix forward; never put a `NOT NULL` back on `properties`.

### C3. Before the migrations of the landlord record (SV-353)

Only for a database that already holds rows; on an empty one these files meet none. They are the eighteen files from
`create_landlord_parties` to `index_inventory_access_logs_landlord_user`, three later ones that only add constraints:
`add_landlord_parties_forgotten_check`, `add_inventory_owner_proofs_end_checks` and `validate_landlord_end_checks`, and
`create_inventory_old_confirmation_answers`, which makes one new table. Their heads say what each one locks. Tests ran them on
throw-away PostgreSQL 17 databases; nothing here ran on a production host.

Which script runs before the start depends on the database. Without the table `landlord_parties` the eighteen are still to
come: `landlord-schema-preflight.sql`, as below. With that table and without the constraint
`chk_landlord_parties_forgotten_empty` the three and the new table are: `landlord-path-status.sql`, and its lines
`forgotten_with_a_value`, `corrected_not_voided` and `typed_value_alone` have to say 0, or the third file fails and the start
ends. Another number goes to the hub; nothing is repaired by hand. With that constraint only the new table is still to come,
and no count is needed before it: it reads no row, waits at most 5 seconds for whoever writes evidence, and can be made while
the nightly backup runs. A start that also brings `add_brokerage_agreement_owner_party` (E05-S12) cannot: that file needs
`brokerage_agreements` alone for a moment, so step 2 holds for it.

1. **Before.** Where the database holds real data, the owner has read the files that are to come and the record holds the date;
   otherwise stop here (SV-353). Then `q landlord-schema-preflight.sql` and keep the output. A line `STOP from 100000`
   that is reached, or a line `STOP unless 0` that is not 0, goes to the owner. From 100,000 rows on, the `index_` files
   of that table have to be built `CONCURRENTLY`. That is decided **before this release is built**: a committed file
   cannot be replaced.
   On a database whose history ends before `V202611061013` the script stops with "does not exist". Count `properties` and
   `property_ownerships` by hand there; the other two tables are created empty by the same start.
2. **When.** Not while the nightly backup runs (section 10): a dump holds every table, and the files
   `add_party_to_inventory_owner_proofs`, `add_party_to_property_ownerships`, `allow_null_properties_owner_id` and
   `add_party_to_inventory_access_logs` need theirs alone for a moment, and so do `add_landlord_parties_forgotten_check`
   and `add_inventory_owner_proofs_end_checks`. An older server can write on the schema after
   any of the files, but the rule of section A stands: one API instance, never an old and a new version together.
3. **Start the new instance.** A start that fails on a lock timeout or a deadlock has changed nothing in that file, and
   the files before it stay: start again. When the same file fails twice, stop and look for what holds its table.
4. **After.** The script again: its lines `STOP unless 0` say 0. After the eighteen, keep the last two numbers of the
   preflight. No constraint of the two tables is left unvalidated, so this gives no row:
   `SELECT conrelid::regclass, conname FROM pg_constraint WHERE NOT convalidated AND conrelid IN
   ('landlord_parties'::regclass, 'inventory_owner_proofs'::regclass);`
   - `owner_rows_disagree` is the baseline of SV-261. It also counts a property with two valid `OWNER` rows of one user,
     which the API reads as one owner.
   - `staff_without_phone` has to be 0 before the paper path is turned on (SV-398). It also counts an account whose
     phone stands in `username` only, which the staff phone rule does find. **0 is not enough:** the script counts
     missing phones, not whether an ADMIN entered a phone or its holder verified it, which the spec asks for as well.
     The other condition is the staff phone read of section 7.

**Go back.** First the count of C4, "Before an older server". When its four lines are 0, the build of the release before
starts on this schema: Flyway ignores later versions that already ran, with
one warning that the schema is newer than its latest migration (tried on a local database, 2026-12-23). No `NOT NULL` is
put back, and a wrong file is mended by a new one, never edited or undone by hand.

### C4. The paper path of an owner (SV-353)

A landlord without an account signs on paper, and staff record what the paper says. The switch is
`PROPERTY_INTAKE_PAPER_PATH_ENABLED`.

**Who.** The owner, for each environment, and `staging-local` before production. The variable counts in every profile, so
look at it before a deploy as well: it is `false` until the conditions hold.

**Conditions.**

- Section C holds and `PROPERTY_INTAKE_ENABLED` is `true`. Without the intake the paper path stays off, and the API writes
  one warning at its start.
- The owner has read the migrations of the landlord record and the record holds the date (step 8 of A1).
- PostgreSQL logs an error with its message alone: the query in step 9 of A1 answers as written there.
- `q landlord-schema-preflight.sql`: `staff_without_phone` is 0, and an ADMIN entered each of these phones or its holder
  verified it (step 4 of C3).
- The staff phone read of section 7 was done on this database.
- Two people at least hold SALES_MANAGER or ADMIN and work no leads. Three where duplicate cases are common: a lead that waits
  behind another one of the same home needs a check by somebody who had no part in either.
- No server and no web app from before the paper path can come back: "Before an older server" below.
- The owner's list for this switch is complete.
- `q landlord-path-status.sql`: each line `STOP unless 0` says 0, and before the first time `landlord_records`,
  `paper_proofs` and `deleted_staff_accounts_with_a_role` say 0 as well. Another number: ask the hub before anything else.

**On.** `PROPERTY_INTAKE_PAPER_PATH_ENABLED=true` in the environment file, restart.

**Check.** The start-up log has no line `the paper path stays off`. On `staging-local`, the intake of a test lead answers
`takesEvidence` `true`, and one landlord without an account goes through the whole flow before production.

**Off.** `false`, restart. What goes on and what does not: "In an incident" below. It takes no record away, so an older
server needs the count first.

**Before an older server.** `q landlord-path-status.sql`, before the rollback of any release from this one on:

- The four lines `before a rollback` (`landlord_records`, `paper_proofs`, `properties_without_user_owner`,
  `withdrawal_notices_unsent`) are all 0: the older build may start as C2 and C3 describe.
- One of them is above 0: no server older than the one that was live when the paper path was turned on, and no web
  client older than its own release, runs on this database again. Roll forward.
- `withdrawal_notices_unsent` alone can be above 0 while the paper path has never been on: staff can withdraw what an
  account confirmed, and the account gets a mail of its own kind (`OWNER_WITHDRAWAL_RECORDED`), which a server from
  before the landlord record cannot read. The row goes once the mail is sent: let this release send it, run the script
  again, and start the older server when all four lines are 0.

**After every deploy.** Each line `STOP unless 0` of the same script says 0. Another number goes to the hub with the
line's name; nothing is repaired by hand. Two of these lines are about whose home it is:

- `properties_without_a_known_owner`: a home names no account, and not exactly one `OWNER` row is valid today that names a
  landlord record. The API then knows no owner for it and refuses the steps that need one.
- `completed_with_another_owner`: a result names the evidence of one landlord record, and its home belongs to another
  owner today.

Nobody writes an owner, an `OWNER` row or a `proof_id` by hand to bring them to 0: the row that is wrong is the evidence
of what went wrong.

**Once a month, while it is on.** `q landlord-path-status.sql`. When `leads_tried_after_a_yes_45_days` is above 0, the same person
runs `q leads-tried-after-a-yes.sql` and gives its answer to one ADMIN as a file. The ADMIN opens the check of each lead on it;
a lead they had a part in answers 403, or shows no `accountConfirmations`, and goes to another checker who had none. Then the
file is deleted. The list goes into no ticket, chat or log.

**In an incident.** `false` and a restart is the first step. After it nobody records new evidence, while checks,
cancellations, withdrawals and reads go on. An intake that is on paper stays on paper, and nothing is deleted.

**The nightly clean-up.** At 04:15 in Vietnam the API ends evidence that waits although its source no longer counts (the lead
was closed, its requirement changed, there is a newer survey or one is asked for, or a photo of the survey is lost), discards
landlord records that nobody uses, and 30 days after the end of a record or of evidence erases its name and phone.

- What it erases does not come back, but from a backup of before that night. When that backup already holds the end of the
  evidence or the record, a later run erases it again, up to 30 days after the restore; a refusal, a cancellation or a withdrawal
  that came after the backup has to be repeated first (section 10). Evidence that it ended and a record that it discarded do not
  come back either: the paper is recorded once more.
- Turning the paper path or the intake off does not stop it.
- `PROPERTY_INTAKE_LANDLORD_CLEANUP_CRON=-` and a restart do. The default is back when the variable is gone and the API
  restarted.
- Its log lines hold counts only. `LANDLORD_CLEANUP` comes every night. `LANDLORD_CLEANUP_UNFINISHED` (WARN) says that rows
  failed, whose errors `LANDLORD_CLEANUP_FAILED` names by class, or with `more=true` that a limit of the night was reached and
  the rest follows the next night. `LANDLORD_CLEANUP_STOPPED` (ERROR) says that the run ended early. When one of them comes
  three nights in a row, tell the hub.

## D. The public listing read on and off (SV-339)

Two switches: the API's `LISTING_PUBLIC_READ_ENABLED` and the web app's `NEXT_PUBLIC_LISTING_PUBLIC_READ_ENABLED`, which
is fixed when the web app is **built**. The API's is the one that protects data.

**Conditions** (ADR-012 "Prerequisites only the owner can provide"; D11-8 in the hub's
`docs/setup/decision-delegation.md`, which is the full list and wins over this one). On 2026-12-22 several do not hold,
so **this section stops here until they do**:

- E07-S4 is in the release and was verified on the staging target with a page opened before the stop: a listing that is
  paused or taken down leaves a page the web app has stored within 10 minutes, 60 in an incident. Without it, a
  suspected fraud stays readable for up to an hour.
- The page signal is on in production (section 17): its three variables are set, the all-pages script ended with its row
  `DONE`, and `scripts/ops/outbox-dead-list.sql` names no row of `listing-page`. That list is asked apart, because the
  query named below counts the dead rows of the other consumer only. "On" has the last check of it.
- The API's release runs before the web app's, and in a rollback the web app goes back before the API. In the other order
  the web app finds no list of the shown listings, takes that for "switched off", and its sitemap names no listing;
  nothing alerts.
- SV-011 is closed or the owner has accepted it in writing; SV-343 has passed; an urgent unpublish is never refused
  (LP-18); the listing of one real landlord went through the whole flow; and "Off" below was rehearsed.
- The web app does not follow a redirect with its service key (SV-352, item 1).
- The web host limits requests per visitor on `/properties/*` and `/rentals/*`, and its plan allows commercial use.
- Somebody watches the alerts. The lawyer has read the public wording. The company's contact channel is real and the
  same in `LISTING_COMPANY_CHANNEL` and in the web app.
- The API and the web server hold the same `LISTING_READ_SERVICE_KEY`, made for production and kept out of preview
  builds, and `LISTING_READ_VISITOR_IP_HEADER` names the header the web host itself writes (SV-345). Proof, before "On":
  a throw-away function on the same web host that returns only the value of that header, called with the header forged,
  returns the real address; then delete it. The API shows this address nowhere. No such header: leave the variable
  empty. Step 7 of A2 passed.
- `q listing-public-read-status.sql`: all three lines `STOP unless 0` say 0. Each code under `published_without_row`
  answers 404 until it is put live or resumed again.

**On.** `LISTING_PUBLIC_READ_ENABLED=true`, restart, check the API. A line `LISTING_PAGE_SIGNAL_OFF` at this start means that
the page signal has no settings: go back to `false` and to section 17. Then build and deploy the web app with
`NEXT_PUBLIC_LISTING_PUBLIC_READ_ENABLED=true` (exactly `true`). When only the API was off and the web app is still the build
from before: after the restart run the all-pages script of section 17 instead of a build. The web app has stored the 404 it
gave meanwhile, and would go on giving it.

**Check.** Without signing in, `<api>` being the API's origin:

```bash
curl -s -o /dev/null -w '%{http_code}\n' "<api>/api/v1/public/listings"             # 200; 404 while the switch is off
curl -s -D - -o /dev/null "<api>/api/v1/public/listings/<a visible code>"           # 200 and Cache-Control: no-store
curl -s -o /dev/null -w '%{http_code}\n' "<api>/api/v1/public/listings/TD-2222-2222" # 404
```

Read one answer in full: no address, name, phone number or internal id. The home page shows the list and a listing
opens, in a private window. Open a test listing's page, then pause the listing: the API answers 404 at once, and the
open page's address is gone from the web app within 10 minutes. Run the query again after a minute:
`rows_the_job_has_not_seen` is 0 and `visible_by_the_job` is one lower.

**Off**, in this order:

1. `LISTING_PUBLIC_READ_ENABLED=false` and, where photo publication is on (E2), also
   `LISTING_PUBLIC_MEDIA_PUBLICATION_ENABLED=false`, and restart: the API answers 404 for every code from then on. A report
   sent from a stored page is still answered as accepted (202) but not kept. The public copies of the photos are removed
   without another step: within about 10 minutes `q listing-photo-copies-status.sql` says 0 for `copies_not_gone`.
2. The all-pages script of section 17, so the pages the web app stored go too. Not before step 1, or the web app stores them
   again. The page signal does not depend on this switch.

When the script's row does not become `DONE`, build and deploy the web app with its switch `false`: it starts with an empty
store. To hide one listing, use the urgent unpublish in the workspace, not the switch. **Check:** the list and one known code
answer 404 at the API, and a page that was open before the switch is gone from the web app once the row is `DONE`.

**Cannot be undone:** what visitors and search engines copied. Before a server rollback below E06-S7: section 7, "The
public read after a rollback".

## E. Listing photos on (SV-390, SV-393); only in releases that hold E06-S13

`q listing-photos-status.sql` prints `listing_photo_tables|missing` on a release without listing photos, and then there
is nothing to turn on.

**Before the deploy that brings E06-S12.** The same query: `survey_media_variants` is at most 1,000,000. `V202612211105`
builds a plain index on that table, and new photo copies wait meanwhile; above that number the owner decides first.

**Conditions:**

- **Every instance runs E06-S13 or a later version, and no older one can come back** (section 7, "The deploy of the photo
  review" and "One version before listing photo uploads are turned on").
- Two private buckets of the listing's own, with a quarantine that expires after one day, and an access key that reaches
  only them. The API does not start when a bucket or the key is the survey's.
- Every instance runs a release with the safety stop of E1 (SV-396): its `application.yml` holds
  `app.listing.media.delete-orphans-until`. An older instance beside it deletes what the stop keeps.
- `APP_LISTING_MEDIA_DELETEORPHANSUNTIL` is set nowhere (E1).
- The listing's key is refused on the survey's buckets and the survey's key on the listing's; a request without a key is
  refused on all of them. The start compares names only.
- The store refuses to overwrite: a second write of one key with `If-None-Match: *` answers 412. For R2 the workflow of
  B1 shows it. Another store is checked by hand in each bucket (*not run*): the second of two equal calls must fail with
  `PreconditionFailed`; then delete the object. Use a key made for this check and revoke it afterwards: the profile
  leaves it in a file.

  ```bash
  aws --profile <listing-photos> --endpoint-url <store> s3api put-object --bucket <bucket> --key check/create-only \
    --body <a small file> --if-none-match '*'
  ```

- `clamd` was restarted with the release's `clamd.conf` (10 threads); the clamd check of section 7 holds.
- A second processor, `listing-media-processor` of `docker/media-processor/compose.yaml`, from the survey processor's
  image, on a network of its own with the API.
- A private spool folder for the listing's bodies, on tmpfs or outside backups: 16 bodies of 20 MB at most at one time.

**Command.** All under `APP_LISTING_MEDIA_`: `STORE=s3`, `S3_ENDPOINT` (https), `S3_QUARANTINEBUCKET`, `S3_MEDIABUCKET`,
`SPOOLDIR`, `SCANNER=clamav`, `CLAMAV_HOST`, `PROCESSOR_KIND=isolated`, `PROCESSOR_HOST`, `PROCESSOR_PORT`,
`PROCESSOR_VERSION`, `PROCESSINGENABLED=true`, and the key in `LISTING_MEDIA_S3_ACCESS_KEY_ID` and
`LISTING_MEDIA_S3_SECRET_ACCESS_KEY`. Restart, and wait until the intake is open: `intake_paused_since` is empty (section
7, "The health of the listing photo intake"); until then every upload is refused. Then
`APP_LISTING_MEDIA_UPLOADENABLED=true` and restart again. A missing or shared part stops the start and is named.

**Check.** Upload a photo that holds a GPS position to a test listing. It becomes ready; `q listing-photos-status.sql`
says 0 for `ready_without_three_copies`; the three copies, fetched with the listing's key, hold no metadata
(`exiftool`). Upload a photo of a survey: it is refused as a duplicate. While both processors work, compare their uids
and networks (section 7, "The two image processors apart").

**Go back.** `APP_LISTING_MEDIA_UPLOADENABLED=false` and restart. Wait until `received_not_finished` is 0, then
`APP_LISTING_MEDIA_PROCESSINGENABLED=false` and restart: turned off first, processing leaves photos that end as failed
after 50 minutes. When the API stops, it begins no further photo and gives the one in hand 10 seconds. What is left waits
for the next start and fails once it is 50 minutes old, so wait for 0 before a longer stop too. After a restore of the
database, keep uploads and processing off and `APP_LISTING_MEDIA_STORE` at `none` until the stored keys were compared
with the rows (the query of E1): section 4 covers survey photos only, and the stop of E1 is a last net, not that check.
Where photo publication is on (E2), turn it off before `APP_LISTING_MEDIA_STORE` becomes `none`, or the start is refused:
the public copies are made of the photos in that store.

**Cannot be undone:** the photos and what people did with them. Before any rollback of the server run the counts of
section 7, "Listing photos before a rollback below E06-S11", "below E06-S12" and "below E06-S13", for each of these slices
the older release does not hold. A count above 0 means roll forward. In `q listing-photos-status.sql`, `photo_rows` shows
the first early, and `finished_photos` with `received_not_finished` the second; no line shows the third.

### E1. The safety stop of the listing photos' clean-up (SV-396)

The store keeps no versions, so a photo deleted by mistake is gone. The sweep deletes a copy in the media bucket that no
row names only when `listing_photos` proves it a left-over: the photo was rejected or failed, or it is ready with other
copies recorded. No photo leaves these states and no part of the app deletes its row, so an older backup says it too.
Every other copy over 60 minutes old that no row names is kept, one or a thousand, for as long as it takes. It means an
empty or wrongly restored database, or an API started with the store settings of another environment. When the store or the
database gives no answer, nothing is deleted either and the next sweep asks again. Sources in the quarantine bucket go at 55
minutes in any case; none that old is used any more.

While one copy is kept, no other copy goes either. A photo that was still being checked at the hour of the backup fails
after the restore, because its source is gone; the copies of a failed photo stay for 12 hours, and longer while another copy
is kept. Restore the right backup within that time, or such a photo is ready there and its files are gone. When this backup
stays, staff see the photo as failed and add it again.

What you see: the ERROR line `The sweep of the listing photos keeps N copies whose photo the database does not know as
checked`, at most every 5 minutes, and the intake paused with `DELETION_OVERDUE`. Reading and removing go on. The pause
lasts until a sweep finds no such copy, however long that takes: the sweep looks back to 48 hours before it began.

No ERROR line does not prove that the database is right: a sweep looks at the photos of the last 48 hours only. Compare the
keys (step 2) after every restore.

1. **Before any row is restored or copied back, stop every API instance.** Delete nothing in the bucket, by hand neither.
2. Compare: is this the right database for these buckets, and is it the backup you meant? List the keys of the media
   bucket outside `health/`, and find those that this answer does not hold:
   `psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -c "SELECT concat_ws('/', photo_id, attempt, variant) AS key FROM
   listing_photo_variants ORDER BY key;"`
3. **Wrong database, wrong bucket or wrong backup:** correct the connection or the store settings, or restore the right
   backup, compare again, and start. The pause ends by itself, after about 15 minutes when left-overs had to wait.
4. **The rows are lost for good** (no better backup exists, and the owner has confirmed that these photos may go): keep the
   result of step 2, set `APP_LISTING_MEDIA_DELETEORPHANSUNTIL` on every instance to a time two hours ahead, with its zone,
   for example `2027-01-20T16:00:00+07:00`, and start. More than 24 hours ahead refuses the start. The start logs that the
   stop is off, and each sweep that uses this logs its counts, page by page. It deletes the copies back to 48 hours before the pause
   began; for older ones see section 7, "A copy of a listing photo that could not be deleted". Then remove the setting. The
   delete cannot be undone.

On a developer's machine a seed that deletes listings leaves the copies of their photos: empty the folder of the local store
too.

### E2. Public copies of listing photos on and off; only in releases that hold E06-S14

A photo that a visible listing shows is copied to a public bucket, under a random name that says nothing about the listing.
The image host in front of that bucket serves it; the API does not. When the photo is no longer shown, both files of the copy
are deleted, their addresses purged from the image host, and asked until they answer 404. With publication off, the default,
no photo is shown and every copy is removed. The removals, the hourly sweep and their alerts run whenever a public store is
configured, whatever the switch says.

**Conditions.** On 2026-12-31 several do not hold, so **this section stops here until they do**. Turning publication on is the
owner's decision, on staging too:

- The public read is on (section D). Without it, photos would be public that no page shows.
- The private store of the listing photos is configured (section E). Without it the start is refused.
- Every instance runs E06-S14 or a later version, and no older one can come back (section 7, "Public photo copies before a
  rollback below E06-S14"). All instances have the same value of the switch, or they copy and remove in turn.
- The brief says what this release does with a photo that may not be used again (SV-575).
- A bucket for these copies alone. It answers only through its own domain: the public development URL (`r2.dev`) is off and it
  has no CORS rule. The image host keeps an image for 1 hour at most or not at all (ADR-013 decision 5). For staging the
  hub's `docs/setup/ops/2026-12-27-listing-media-staging-cloudflare-guide.md` has every step.
- For production also: a photo whose permission was withdrawn or narrowed left the image host of staging in time (SV-355), and
  a purge by address was seen to drop an image that was asked for with another `Origin` or `X-Forwarded-Host` header as well.
  Without the second such an image may stay for as long as the image host keeps it.
- Two tokens, made for this environment. The publish token reads and writes objects of this bucket and nothing else. The purge
  token purges this one domain and is tied to the network address of the API. Write down **the day each of them expires and the
  day it is replaced, 14 days earlier**: nothing warns before a token expires.

**Settings.** All of them, for a store in R2:

| Variable | Value |
|---|---|
| `LISTING_PUBLIC_MEDIA_STORE` | `s3`; `none` is the default (`local` is for a developer's machine and refused in production) |
| `LISTING_PUBLIC_MEDIA_S3_ENDPOINT` | the address of the store, `https` |
| `LISTING_PUBLIC_MEDIA_S3_BUCKET` | the public bucket; the start is refused when it is a private one of listing or survey |
| `LISTING_PUBLIC_MEDIA_S3_ACCESS_KEY_ID`, `LISTING_PUBLIC_MEDIA_S3_SECRET_ACCESS_KEY` | the publish token. **Secret** |
| `LISTING_PUBLIC_MEDIA_BASE_URL` | the address of the image host: `https://` and the host, without a `/` at the end |
| `LISTING_PUBLIC_MEDIA_ZONE_ID` | the zone of that host |
| `LISTING_PUBLIC_MEDIA_PURGE_TOKEN` | the purge token. **Secret** |
| `LISTING_PUBLIC_MEDIA_PUBLICATION_ENABLED` | `false` until step 4 below |

A missing one, or one that is private elsewhere, stops the start and is named, never its value.

**On.** `<store>`, `<bucket>` and `<base url>` are the values above.

1. Before: `q listing-photo-copies-status.sql` says 0 for `copies_not_gone` and `failed_photos`.
2. Put one test object into the bucket with the publish token and look at it (*not run*). Use a profile made for this check
   and remove it afterwards: it leaves the token in a file. The second command answers 200:

   ```bash
   aws --profile <publish> --endpoint-url <store> s3api put-object --bucket <bucket> --content-type image/jpeg \
     --key 00000000000000000000000000000000/400.jpg --body <a small jpg> --if-none-match '*'
   curl -s -o /dev/null -w '%{http_code}\n' "<base url>/00000000000000000000000000000000/400.jpg"
   ```

3. Set the store with publication still `false`, and restart. No record explains the test object, so the first sweep, 2 minutes
   after the start, deletes it, purges its address and asks for it. That shows once, on the real store, that the API's own delete
   and purge are accepted. The log has `LISTING_PUBLIC_PHOTO_SWEEP deleted=1` and one ERROR line,
   `LISTING_PUBLIC_PHOTO_SWEEP_UNRECORDED count=1`, which is right this once, and the `curl` of step 2 answers 404. With
   `LISTING_PUBLIC_PHOTO_SWEEP_FAILED` or `LISTING_PUBLIC_PHOTO_SWEEP_STILL_PUBLIC` instead, stop here: a token, the bucket or
   the address is wrong, or the store does not take the delete. Remove the object by hand.
4. `LISTING_PUBLIC_MEDIA_PUBLICATION_ENABLED=true` on every instance, and restart.

**Check.** The listing job finds what is shown now within a minute. Then `copies_live` grows, `copies_copying` falls to 0 and
`failed_photos` stays 0. For a test listing with photos, take one line of `listing-image-addresses.sql` (section 18):
`curl -s -D - -o image.jpg "<base url>/<line>"` answers 200 with `Content-Type: image/jpeg` and
`Cache-Control: public, max-age=31536000, immutable`, and the file holds no metadata (`exiftool`). Pause that listing: the same
address answers 404 within 10 minutes, normally within seconds. Resume it: the photo comes back at another address.

**Off.** `LISTING_PUBLIC_MEDIA_PUBLICATION_ENABLED=false` on every instance and restart; the store and both tokens stay. No
photo is shown from then on, and the first sweep, 2 minutes after the start, has every copy removed. **Check:**
`q listing-photo-copies-status.sql` says 0 for `copies_not_gone` within about 10 minutes, or later with more than 600 listings
(section 18). Only then may `LISTING_PUBLIC_MEDIA_STORE` become `none`: the API does not start without a public store while a
copy is not gone, because nothing would remove it.

**Failed photos.** A photo that could not be copied is not shown, and nothing tries again until an operator says so; the other
photos of its listing are not touched. `q listing-photo-copies-status.sql` counts them by cause, one line `failed_photos_<CODE>`
each. Mend the cause first:

| Code | What it says |
|---|---|
| `SOURCE_MISSING`, `SOURCE_DIFFERS` | the private file is not there, or is not the one its row describes: nothing was made public. Compare the private store with the rows (E1) |
| `SOURCE_UNAVAILABLE` | the private store did not answer 6 times in about 20 minutes |
| `PUBLIC_STORE_UNAVAILABLE` | the public store did not take the files 6 times: the publish token, the bucket or the store |
| `LISTING_BUSY` | another transaction held the listing (section 16) |
| `PUBLIC_KEY_TAKEN`, `LEASE_ENDED`, `UNEXPECTED` | the log says more, at the lines `LISTING_PHOTO_COPY_ATTEMPT_FAILED` with the photo's id |

Then one photo by its id, or every photo of a cause:

`psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -v photo=<photo id> -f scripts/ops/listing-photo-copies-retry.sql`
`psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -v cause=<CODE> -f scripts/ops/listing-photo-copies-retry.sql`

It prints how many photos and listings it was. With an error nothing was written: no photo failed for this, or the row is held at
the moment, and then run it again. **Check** a few minutes later: `failed_photos` fell by that number and `copies_live` grew. A
photo that is no longer shown, or that may not be used again, gets no copy and is not counted as failed any more.

**The ERROR lines** and what each asks for. None names an address, a key or a bucket:

| Line | What to do |
|---|---|
| `LISTING_PHOTO_COPIES_FAILED code= photos= firstPhotoId=` | these photos are given up: "Failed photos" above |
| `LISTING_PHOTO_COPY_REMOVAL_FAILED photoId= code=` | a photo that left the website may still answer at its address. It is tried again, every 5 minutes when the copy was public (`OUTBOX_REMOVAL_FAILED` of `listing-photo-removal` beside it) and every minute when it never was. Section 18 at once: with `PURGE_FAILED` or `STILL_PUBLIC` the entry on a purge, with another code the one on a delete |
| `LISTING_PUBLIC_PHOTO_SWEEP_UNRECORDED count=` | the sweep removed objects that no record explains. One or two after a restart or a slow store are late writes, and many are right after a restore (section 4). When it comes back every hour, somebody else writes to the bucket |
| `LISTING_PUBLIC_PHOTO_SWEEP_FOREIGN_KEYS count=` | the sweep removed objects under names the API never gives: somebody writes there by hand or with the publish token. Look into the store's own log, and replace the token when nobody can explain it |
| `LISTING_PUBLIC_PHOTO_SWEEP_STILL_PUBLIC count=` | the object is deleted and its address still answers; no later run comes back to it. Section 18, the entry on a purge, at once |
| `LISTING_PUBLIC_PHOTO_SWEEP_FAILED code=` | the run broke off, and the next one finds the same again. Twice in a row with `PUBLIC_STORE_UNAVAILABLE`: the publish token, the bucket or the store. With `UNEXPECTED` the WARN line before it names the class of the error |
| `LISTING_PUBLIC_PHOTO_SWEEP_LISTINGS_BUSY count=` | publication is off, and the copies of so many listings stay until the next run, because another transaction held the listing. Look for it as in section 16 |
| `LISTING_PUBLIC_PHOTO_SWEEP_OVERDUE` | no sweep came to its end for 2 hours: section 18, "No sweep finished" |

**Replace a token** before the day it expires, or when it may be known to somebody else: make the new one, set it, restart, and
take the old one away once the next sweep has ended (`LISTING_PUBLIC_PHOTO_SWEEP deleted=`). A sweep that deletes nothing does
not use the purge token, so check a new one with the test object of "On", steps 2 and 3; publication may stay on for that.

**Cannot be undone:** what visitors, search engines and other sites have saved.

## 1. Containment order for an incident

1. **Stop new work on files.**
   - A decoder or scanner problem (for example a decoder CVE): set `app.survey.media.processing-enabled=false` and
     restart. The worker stops, intake pauses (`PROCESSING_OFF`), reads go on.
   - A wide incident (photos that must not be shown at all): set `app.survey.media.serving-enabled=false` and restart
     (section 3). Every content read answers 503 `MEDIA_SERVING_DISABLED`; the lists still work.
2. **List the affected photo ids**, as lines `checklistId mediaId`: by `processor_version` of their variants, or by
   id from the incident report. Read-only SQL on `survey_media` and `survey_media_variants` is fine for this list.
3. **Hold them** with `hold-media.sh` (section 2), reason `SECURITY_INCIDENT`, or `CREDENTIAL_EXPOSURE` when a
   Sunvibe system secret shows in a photo or its caption.
4. **Switch back on** what step 1 turned off, and restart.
5. **Release after the review**, one photo at a time, with `POST /api/v1/staff/survey-media/{mediaId}/hold-release`
   and `{}` as an ADMIN. Release a `CREDENTIAL_EXPOSURE` hold only after the exposed secret is rotated; its caption
   stays hidden from non-ADMIN viewers after the release. A removed photo's content deletion is requested at its
   release (done within 24 hours).

## 2. Bulk hold: `hold-media.sh`

```bash
scripts/ops/hold-media.sh affected.txt SECURITY_INCIDENT https://api.sunvibe.vn
# it asks for the access token of an ADMIN account and does not show it (read -rs)
```

- `affected.txt`: one `checklistId mediaId` per line; blank lines and `#` comments are skipped; an id listed twice is
  held once.
- One hold request per id and no other request (no list read, which would count in the ADMIN's read budget).
- Each id is reported as `held` (the photo is held now), `already-held <REASON>` (it was held earlier with that other
  reason, which stays: a hold on a held photo is a no-op that keeps the first reason, so check before releasing a
  `CREDENTIAL_EXPOSURE` hold), `not-found` or `refused <status>`; a summary line follows. The exit status is 1 when
  any id was not found or refused (re-run the script with those lines after checking them), 2 on a usage error or a
  missing token.
- Each hold is checked, versioned and written as one security event by the server (spec A-23), exactly like a hold
  from the page.
- The token is typed at the script's prompt (not shown, never in the shell history), or taken from
  `SUNVIBE_ADMIN_TOKEN` when that is already set (to set it by hand: `read -rs SUNVIBE_ADMIN_TOKEN; export
  SUNVIBE_ADMIN_TOKEN`, never `export SUNVIBE_ADMIN_TOKEN=<token>`). It reaches `curl` through a config on stdin: it is
  never printed, stored or put on a command line. The base URL must be `https://` (`http://` only for this machine).
  Needs `bash` and `curl`.

## 3. Serving switch restart

`app.survey.media.serving-enabled` is read at start-up. To change it, set the property (environment variable
`APP_SURVEY_MEDIA_SERVING_ENABLED`) and restart every instance. While it is off, content reads answer 503 with
`Retry-After`, lists show `servingEnabled: false`, and uploads, processing, removal, hold and clean-up go on.

## 4. Reconciliation after a database restore

A restore can bring back photo rows whose stored objects were deleted after the backup (spec 5.1). It also loses the rows
of every photo stored after the backup. Those photos are still in the bucket. The clean-up keeps them and pauses intake
(section 6.1), but intake then stays closed until somebody has decided about them, and the files of photos that were
being checked at the hour of the backup stay for 12 hours only. So before the first start of any API instance on the
restored database:

- Keep every API instance stopped while rows are restored or copied back, also for a repair later.
- Compare all keys, not a sample. List every key under `media/` into a file, one per line (an S3 client), then in psql:

  ```sql
  CREATE TEMP TABLE bucket_keys (key text PRIMARY KEY);
  \copy bucket_keys FROM 'keys.txt'
  -- every stored object without a row; an empty status means that the photo's own row is missing too
  SELECT b.key, m.status FROM bucket_keys b
  LEFT JOIN survey_media_variants v ON v.storage_key = b.key
  LEFT JOIN survey_media m ON m.id = split_part(b.key, '/', 2)
  WHERE v.storage_key IS NULL ORDER BY b.key;
  ```

  In a sound database this is empty or a few left-overs. After a restore, take every object it names for a photo that
  the backup lost, also one with a status: a photo still waiting at backup time may have been finished after it.
- For lost photos, restore a newer backup if there is one. Otherwise copy the objects first, under the same keys, to a
  private bucket of the same account without a public URL, custom domain or CORS rule; never to a personal machine, and
  not under `media/` of the live bucket. No deletion job reaches the copy: delete it as soon as the rows are back or the
  loss is confirmed.
- To run the API meanwhile without any clean-up, start it with uploads off (`app.survey.media.upload-enabled=false`) and
  every media adapter set to `none`: then no sweep, listing or content deletion is scheduled, and photos are off. Keep
  that short, because removed photos and raw sources are not deleted in that time either.

1. **When:** for the first start after a database restore only. Keep uploads off
   (`app.survey.media.upload-enabled=false`) and set `APP_SURVEY_MEDIA_RECONCILE_AFTER_RESTORE=true` on one instance.
2. **What it does:** at start-up it lists `media/<mediaId>/` for every READY photo not yet marked and marks the
   photos with a missing variant `CONTENT_MISSING` (not served; the page shows them as not available). It deletes
   nothing and logs counts only (`Survey media restore reconciliation: N READY photo(s) checked, M marked ...`).
   It marks nothing, and logs `restore reconciliation stopped`, when the store does not answer its probe, when the
   media bucket lists nothing while READY photos exist, or when more than half of at least 20 photos with variants
   miss every variant: those are the signs of a wrong bucket or wrong credentials. Fix the store settings and start
   again. Only when the loss is real and confirmed, set `APP_SURVEY_MEDIA_RECONCILE_AFTER_RESTORE_FORCE=true` for that
   one start as well.
3. **How long:** one store listing per READY photo. Measured on the local test store (Task A22): 10,000 photos in
   about 9 seconds; on R2 each listing is one request, so expect minutes per 10,000 photos (and one Class A
   operation each).
   Before the start, take the start time from the database, five minutes early for clock skew between the API and the
   database (the mark is written with the API's clock), in the psql session you use for the later queries:
   `SELECT now() - interval '5 minutes' AS start_time;` (it carries its offset; a time typed without one is read in the
   session's time zone). Note the count of photos it may mark:
   `SELECT count(*) FROM survey_media WHERE status = 'READY' AND content_missing_at IS NULL AND content_deleted_at IS NULL;`
   after it: `SELECT count(*) FROM survey_media WHERE content_missing_at >= '<start time>';` with the value of
   `start_time` as written by psql.
4. **Undo a mistaken run:** the application never clears the mark. Only this job writes `content_missing_at`, so
   one run's marks are found by its start time; in one transaction:
   `UPDATE survey_media_sets SET set_version = set_version + 1 WHERE checklist_id IN (SELECT checklist_id FROM
   survey_media WHERE content_missing_at >= '<start time>');`
   `UPDATE survey_media SET content_missing_at = NULL, version = version + 1 WHERE content_missing_at >= '<start time>';`
5. **Then:** remove the property (and the force setting) and restart (they must not stay on). Let the sweep and the daily full listing remove
   the left-overs of the photos the restored database knows; check that no `ORPHAN_OVERDUE` incident stays open. While
   one photo has lost its row they delete nothing and pause intake: section 6.1. Tell the
   holders of the marked photos to upload them again as new photos.

**The public copies of listing photos after a restore** (section E2; releases with E06-S14). The restored database knows nothing
of the copies made since the backup, and may call a copy live whose files are gone. So every copy is made again:

1. For the first start on the restored database set `LISTING_PUBLIC_MEDIA_PUBLICATION_ENABLED=false` on every instance. The store
   and both tokens stay configured.
2. Let it run. The sweep removes every object that this database does not know, which it reports once as
   `LISTING_PUBLIC_PHOTO_SWEEP_UNRECORDED count=`, and has every copy removed that it does know.
3. Turn publication on again only when all three hold: `q listing-photo-copies-status.sql` says 0 for `copies_not_gone`; one sweep
   ended with `LISTING_PUBLIC_PHOTO_SWEEP deleted=0`; and every withdrawal of the photo permission that was recorded after the
   backup is recorded again (section 7, "The two dates of the photo permission against the records").

## 5. Index recovery

The survey-media migrations create their indexes inside the migration's transaction (no `CREATE INDEX
CONCURRENTLY`), so a failed migration rolls back and leaves no invalid index: nothing to recover by hand. Re-run the
deployment after fixing the cause.

## 6. Intake stays paused after its cause is fixed

A sweep that finds everything clean still keeps intake paused while a full listing run holds orphans it could not
delete (spec A-18, 4.4 step 4, SM-14): the open run with `undeleted_count > 0`, or the latest finished run when it
listed to the end with `undeleted_count > 0`. The sweeper then logs "intake stays paused: a full listing run kept
orphans it could not delete" every 5 minutes, and the listing logged the orphans it could not delete (run id, photo
id, error code; at most 10 per page, then the page's count). The block ends by itself when the next run ends: listing
to the end decides with its own count, and a run abandoned after 24 hours blocks nothing, so no run blocks for ever
(at worst about two days from the blocking run's start: the next run starts 24 hours after it, and is abandoned 24
hours later). An abandoned run lifts the block without those deletions confirmed; the next complete run finds them
again. A run also pauses intake (`DELETION_OVERDUE`) and opens or counts in an `ORPHAN_OVERDUE` incident with each
page that finds an orphan over 24 hours, so a pause can come back within one run after a sweep resumed. Read only (no
write to these tables is part of this procedure):

```sql
-- the runs, newest first: OPEN, COMPLETE (listed to the end) or ABANDONED
SELECT id, started_at, finished_at, keys_seen, undeleted_count,
       CASE WHEN finished_at IS NULL THEN 'OPEN' WHEN start_after_key IS NULL THEN 'COMPLETE' ELSE 'ABANDONED' END
FROM survey_media_listing_runs ORDER BY started_at DESC, id DESC LIMIT 10;
-- the two parts of the block, as the sweeper reads them
SELECT EXISTS (SELECT 1 FROM survey_media_listing_runs WHERE finished_at IS NULL AND undeleted_count > 0) AS open_blocks,
       COALESCE((SELECT start_after_key IS NULL AND undeleted_count > 0 FROM survey_media_listing_runs
                 WHERE finished_at IS NOT NULL ORDER BY started_at DESC, id DESC LIMIT 1), false) AS finished_blocks;
-- when the next run is due (the hourly poll starts it)
SELECT max(started_at) + interval '24 hours' AS next_run_due FROM survey_media_listing_runs;
-- the pause itself
SELECT intake_paused_since, pause_reason, failure_seq, last_sweep_ok_at FROM survey_media_health WHERE id = 1;
```

The count also holds objects that wait out their 12 hours, where nothing failed: section 6.1.
Fix what made the deletes fail first (R2 status, the token still Object Read & Write on the media bucket, no bucket
lock). Several ABANDONED runs in a row mean the listing cannot finish within 24 hours: that is the 4.12 upgrade
trigger far exceeded, or a page that fails every time (see the run's "stopped a run" error log), and it goes to the
owner. Changing `undeleted_count`, `start_after_key`, `started_at` or `finished_at` by hand is not the procedure: they
encode the run's outcome and the next due time.

### 6.1 The orphan safety stop

The store keeps no versions, so a photo deleted by mistake is gone. The sweep and the full listing delete an object under
`media/` over 60 minutes old that no variant row references only when the row of its photo proves it a left-over: the
photo was rejected, failed or cancelled, or it is ready with other objects. No photo leaves these states and no part of
the app deletes such a row, so an older backup says it too. While one other object without a row is there, the
full listing deletes none at all, nor does the sweep while it sees one, for as long as it takes. It means an empty or wrongly restored database, or an API started with the store
settings of another environment. Raw sources under `quarantine/` are still deleted.

A photo that was still being checked at the hour of the backup fails after the restore, because its source is gone; its
objects stay for 12 hours, and longer while another object is held. Meanwhile each sweep logs the warning `Survey media
sweep: N object(s) of photos whose check did not succeed go 12 hours after it ended`. Restore the right backup within that
time, or such a photo is ready there and its files are gone. The sweep does not see a photo older than two days; there
the full listing logs the warning and opens the incident. An incident with this warning alone, without the error below, is
also what a downtime of half a day leaves in a sound database: when nothing was restored, wait. It ends by itself, after
the next full listing at the latest, and the override does not shorten it.

What you see: the error log `Survey media orphan deletion stopped: N object(s) under media/ belong to no photo ...`,
an open `ORPHAN_OVERDUE` incident, and intake paused with `DELETION_OVERDUE`. The full listing also counts the objects it
kept in `undeleted_count`, so a clean sweep does not open intake again. For the full extent read that count: the
incident's `media_count` is that of the last loop that wrote it. Reads and removals go on.

1. **Before any row is restored or copied back, stop every API instance.** Delete nothing in the bucket, by hand neither.
2. Compare: is this the right database for these buckets, and is it the backup you meant? List the objects without a row
   with the query of section 4. The logs name only the first 20 photos, mostly the oldest, so they do not answer this.
3. **Wrong database, wrong bucket or wrong backup:** correct the connection or the store settings, or restore the right
   backup (section 4), and start again. One of the next two sweeps clears the pause; if a full listing had stopped too, the first
   sweep after the next listing does, about 25 hours at most after that one started.
4. **A file somebody put there by hand:** its name is no photo id. The part between `media/` and the next `/`
   is not 26 characters of 0-9 and A-Z without I, L, O and U that begin with 0 to 7. Move it to another private bucket, never to a
   personal machine; the next sweep and the next full listing clear the pause.
5. **The rows are lost for good** (no better backup exists, and the owner has confirmed that these photos may go): keep
   the result of the query, set `APP_SURVEY_MEDIA_DELETE_ORPHANS_FORCE=true` on every instance (one without it would stop
   again) and start. The start logs that the stop is off, and each pass that would have stopped logs its
   counts. The sweep deletes those back to 48 hours before the pause at once, except those in their 12 hours; the full
   listing deletes the rest in its next run, at most about 25 hours after the last one started, and intake opens after
   that, or one run later when it found files still in their 12 hours. Then remove the property and restart (it must not
   stay on). The delete cannot be undone.

Take the decision to the owner the same day. The kept objects may include photos whose holder removed them after the
backup, and removed content has to be gone within 24 hours (ADR-011 decision 6). That is a reason to decide soon, never
to use the override without the conditions of 5.

## 7. Go-live and deploy checks

Before uploads are turned on in production (spec 9.4), and at each deploy where noted:

- **clamd timeout and threads** (deployed values, not the committed ones; `ClamdTimeoutRelationTest` and
  `ListingMediaDeploymentFilesTest` check only those): the API's `app.survey.media.clamav.timeout` and
  `app.listing.media.clamav.timeout` (default 30 s each) are at least clamd's `MaxScanTime` + 10 s
  (`docker/clamav/clamd.conf`: 20000 ms), and clamd's `MaxThreads` (there 10) is at least the scans and probes that can
  run at once: survey's worker concurrency (`app.survey.media.worker.concurrency`, default 2) + 1 probe + 1 listing photo
  scan + 1 listing probe, so 5, times the number of API instances (10 for two). A scan waiting for a clamd thread counts
  against the client timeout. Read the deployed values with
  `docker exec <clamd container> clamconf | grep -E 'MaxScanTime|MaxThreads'` and the API's environment.
- **clamd scans with the newest signatures** (both photo intakes pause with `SCANNER` when the ones clamd has loaded are
  older than 48 hours). freshclam looks for new ones every 2 hours. clamd finds them on the volume by itself, within 20
  minutes (`SelfCheck`), except those that arrive while it loads at its start; for these `start-clamd.sh` has clamd
  load once more. The line `WARNING: Clamd was NOT notified` of freshclam is normal: it has no way to clamd (ADR-011
  decision 4). Compare what clamd has loaded with what is on the volume; the number after the first `/` and
  `Version` are the same:
  `docker exec <clamd container> clamdscan --config-file=/etc/clamav-sunvibe/clamd.conf --version`
  `docker exec <freshclam container> sh -c 'sigtool --info /var/lib/clamav/daily.c[lv]d' | grep -E 'Version|Build time'`
  - The volume is newer for more than 20 minutes: clamd missed them, and its log goes on saying `SelfCheck: Database status
    OK`. Have it load them, without a restart:
    `docker exec <clamd container> clamdscan --config-file=/etc/clamav-sunvibe/clamd.conf --reload`
    Its log says `Database correctly reloaded` within a minute, and the next clean sweep opens the intakes.
  - Both are the same and older than 48 hours: freshclam gets nothing new. Its log says why.
- **The two image processors apart** (ADR-013 decision 2; `ListingMediaDeploymentFilesTest` checks only the committed
  files): survey's and the listing's container never run a file under the same uid of the host and never share a network.
  While each has a run (upload a survey photo and a listing photo; repeat the command, a run lasts a second or two),
  list the uids of both containers' processes and compare: `docker top <container> -eo uid,pid,comm`. Beside uid 0,
  survey's shows only 10101 to 10103 and the listing's only 10201 and 10202. No name may be in both answers of
  `docker inspect -f '{{range $name, $network := .NetworkSettings.Networks}}{{$name}} {{end}}' <container>`. If a uid or
  a network is in both, stop the listing's processor and correct its `--slot-uid-base` or its networks first
  (`docker/media-processor/compose.yaml`); listing photos wait meanwhile, for 50 minutes at most, then they fail.
- **`survey_access_logs` size before `V202611021403`** (the deploy that brings the media-list index): the index is
  built inside the migration's transaction and holds a SHARE lock on the table (writes wait, reads go on) while it
  builds; it took about 5 s on 12 M rows. The migration waits at most 5 s for that lock (`lock_timeout`), during which
  writes queue too, then fails and the deploy rolls back. Check the size first (the estimate is -1 on a table never
  analyzed; then use `SELECT count(*) FROM survey_access_logs;`):
  `SELECT c.reltuples::bigint, s.n_live_tup, s.last_autoanalyze FROM pg_class c JOIN pg_stat_user_tables s ON
  s.relid = c.oid WHERE c.oid = 'survey_access_logs'::regclass;` Above about 10 M rows, deploy in a quiet window.
- **The checklist review deploy (`V202611041530` to `V202611041534`; owner decision 2026-11-04):** stop every old API
  instance before the new one starts, in a quiet window; no overlap. `V202611041530` and `V202611041532` change the type
  of `owner_lead_activities.reference_detail` and `survey_checklists.status`, and an old instance that keeps serving can
  fail reads with `cached plan must not change result type`. `V202611041532` also takes four table locks in one
  transaction: reads of `survey_checklists` stop while it runs, and each lock wait is bounded by the 5 s `lock_timeout`,
  after which the file rolls back. These times were not measured.
  1. Before: nothing long-running should hold these tables; every row of this query can make a lock wait fail:
     `SELECT pid, state, now() - xact_start AS age FROM pg_stat_activity WHERE xact_start IS NOT NULL AND pid <>
     pg_backend_pid() AND now() - xact_start > interval '2 seconds';`
  2. Start the new instance with `app.survey.checklist.submission-enabled` false (the default).
  3. After: `SELECT conrelid::regclass, conname FROM pg_constraint WHERE NOT convalidated;` answers no row, then run
     `ANALYZE survey_checklists; ANALYZE owner_lead_activities;` (the type change dropped their column statistics).
  4. Turn the switch on only when no old instance can come back: there is no rollback after the first submit or
     QUALIFIED.
- **The requalification deploy (`V202611051940` to `V202611051942`; property-create requalification spec 5.2, 7):**
  stop every old API instance before the new one starts, in a quiet window; no overlap. An old instance that keeps
  serving can fail native `select *` reads of `survey_checklists` with `cached plan must not change result type` (not
  reproduced), and after a first mark it reads a withdrawn PASSED as current. `V202611051940` holds an ACCESS EXCLUSIVE
  lock on `survey_checklists` (reads stop) for catalog work only; `V202611051941` scans the table with reads and writes
  going on; `V202611051942` builds a unique index under a SHARE lock (writes wait), a full scan of a table with one row
  per revision, justified by its small size before go-live. Each lock wait is bounded by the 5 s `lock_timeout`, after
  which the file rolls back and a restart retries it. The run times are not bounded and were not measured (SV-090).
  1. After the stop, before the start: the first two queries must answer no row, and the third gives the size to note.
     A row in the first makes `V202611051942` fail with 23505 and the new binary cannot start: do not start it, take it
     to the owner. There is no repair template: the command that marks a revision exists only in the new binary. A row
     in the second: wait for that session to finish, then run the query again. If the table is no longer small, take
     the build time of the index to the owner too.
     `SELECT lead_id, intent_cycle, count(*) FROM survey_checklists WHERE status = 'PASSED' GROUP BY 1, 2 HAVING
     count(*) > 1;`
     `SELECT l.pid, l.mode, l.granted, a.state, now() - a.xact_start AS age FROM pg_locks l JOIN pg_stat_activity a
     USING (pid) WHERE l.relation = 'survey_checklists'::regclass AND l.pid <> pg_backend_pid();`
     `SELECT count(*), pg_size_pretty(pg_total_relation_size('survey_checklists')) FROM survey_checklists;`
  2. Start the new instance. A failed file stays out of the history and a restart retries it.
  3. After, before traffic: three rows with `success` true, whose `execution_time` (ms) is the measurement to keep;
     no unvalidated constraint; the index valid and unique:
     `SELECT version, success, execution_time FROM flyway_schema_history WHERE version IN ('202611051940',
     '202611051941', '202611051942');`
     `SELECT conrelid::regclass, conname FROM pg_constraint WHERE NOT convalidated;`
     `SELECT i.indisvalid, i.indisready, i.indisunique FROM pg_index i WHERE i.indexrelid =
     'uq_survey_checklists_current_passed_per_cycle'::regclass;`
  4. Reconciliation, at any time after the first mark; each must answer no row (the second finds a mark without its
     row, or a row without its mark):
     `SELECT lead_id, intent_cycle, count(*) FROM survey_checklists WHERE status = 'PASSED' AND requalified_at IS NULL
     GROUP BY 1, 2 HAVING count(*) > 1;`
     `SELECT c.id, c.requalified_at, r.marked_at FROM survey_checklists c LEFT JOIN survey_checklist_requalifications r
     ON r.checklist_id = c.id WHERE c.requalified_at IS DISTINCT FROM r.marked_at;`
  5. An older binary is safe only before the first mark (not rehearsed); after it, fix forward only. Before any
     rollback all three must be 0: `SELECT (SELECT count(*) FROM survey_checklist_requalifications) AS rows, (SELECT count(*) FROM
     survey_checklists WHERE requalified_at IS NOT NULL) AS marks, (SELECT count(*) FROM owner_lead_activities WHERE
     type = 'REQUALIFICATION_MARKED') AS history;`
- **The deploy of the photo review (`V202612221000` to `V202612221007`; listing-publish E06-S13; SV-424):** stop every
  old API instance before the new one starts; no overlap. Code older than E06-S13 cannot read what the new code writes
  ("Listing photos before a rollback below E06-S13" below), and it asks neither for the health of the intake nor for the
  mark of a photo. The files add columns, checks (one replaces an older one), one index and two tables. Each lock wait is
  bounded by 5 s; then the file rolls back, and a restart retries it. `V202612221001` builds its index while writes to
  `listing_revision_photos` wait. The run times were not measured. A first start on an empty database needs step 2 only.
  1. After the stop, before the start:
     `psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -c "SELECT count(*) FROM listing_revision_photos;"`
     The index was judged short to build because this table holds a few test photos at most. If it holds many, take the
     build time to the owner first. A database from before E06-S11 has no such table: nothing to count here, but this deploy
     then brings E06-S12 too, so do the check of section E, "Before the deploy that brings E06-S12".
  2. After the start: `files` must be 8, `not_validated` 0, `cover_index` 1 and `health_rows` 1:
     `psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -c "SELECT (SELECT count(*) FROM flyway_schema_history WHERE success AND
     version BETWEEN '202612221000' AND '202612221007') AS files, (SELECT count(*) FROM pg_constraint WHERE NOT
     convalidated) AS not_validated, (SELECT count(*) FROM pg_index WHERE indexrelid =
     'uq_listing_revision_photos_cover'::regclass AND indisvalid AND indisunique) AS cover_index, (SELECT count(*) FROM
     listing_media_health) AS health_rows;"`
     With another number keep photo uploads off and find the cause first. The health row starts paused with
     `NOT_STARTED`. While `APP_LISTING_MEDIA_STORE` is `none` (the default) no sweep runs and the row stays so, which is
     right until section E. After that the first clean sweep opens the intake (the health entry below).
- **The deploy of the public photo copies (`V202612311000` to `V202612311003`; listing-publish E06-S14):** the server first,
  then the web app, and photo publication stays off (section E2). The files add three empty tables and two columns with a
  constant default to `listing_public_fingerprints`. They rewrite nothing; each waits at most 5 s for its lock, then it rolls
  back and a restart retries it. The run times were not measured.
  1. After the stop, before the start: `LISTING_PUBLIC_MEDIA_STORE` and `LISTING_PUBLIC_MEDIA_PUBLICATION_ENABLED` are not set, or
     `none` and `false`. The newest migration of the database is below `202612311000`, or Flyway refuses the start:
     `psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -c "SELECT max(version) AS newest FROM flyway_schema_history WHERE success;"`
  2. After the start: `files` must be 4, `not_validated` 0 and `active_index` 1, and `q listing-photo-copies-status.sql` says 0 in
     every line and `none` for the oldest:
     `psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -c "SELECT (SELECT count(*) FROM flyway_schema_history WHERE success AND
     version BETWEEN '202612311000' AND '202612311003') AS files, (SELECT count(*) FROM pg_constraint WHERE NOT
     convalidated) AS not_validated, (SELECT count(*) FROM pg_index WHERE indexrelid =
     'uq_listing_photo_copies_active'::regclass AND indisvalid AND indisunique) AS active_index;"`
     The two new consumers of the outbox, `listing-photo-copies` and `listing-photo-removal`, take their rows at once and do
     nothing without a public store.
- **Public photo copies before a rollback below E06-S14** (listing-publish E06-S14 spec 5.11): older code deletes the image rows
  with their publication, but it knows nothing of the copies. Whatever is public when it starts stays public, and nothing
  removes it.
  1. `LISTING_PUBLIC_MEDIA_PUBLICATION_ENABLED=false` on every instance, and restart. The public store and both tokens stay
     configured, because the removals need them.
  2. Wait until no copy is left, about 10 minutes. This must answer 0 before the older version starts:
     `psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -c "SELECT count(*) FROM listing_photo_copies WHERE state <> 'GONE';"`
     When it does not fall, read the ERROR lines (section E2).
  3. No time to wait: section 18, "A delete fails", with the image domain switched off. Nothing deletes a copy while the older
     version runs, so the domain stays off until the newer one runs again and step 5 of that entry allows it.
  The tables and the columns stay; they do not disturb the older code. Rows of the two consumers written before the rollback go
  `DEAD` there (section 11). A rollback further down needs this entry too, beside the older ones: code older than E05-S9b reads
  no withdrawal either.
- **A deploy that stops at a `VALIDATE CONSTRAINT` file** (`V202611201102`, `V202611230901` and every other file that
  validates a CHECK; SV-333, SV-337): the start fails with `check constraint "<name>" of relation "<table>" is violated
  by some row` (23514). A lock timeout (55P03) is not this case: start again. The failed file rolled back and is not in
  the history; the files before it stay applied. So the rule already refuses every new row that breaks it, and every
  change of an old row that leaves it broken; only the old rows were not proven. No such row is known, and an empty
  database has none.
  1. Stop the new instance (`docker compose ... stop api`): its restart policy would start it again and again. Edit
     neither the file, the constraint nor `flyway_schema_history`. The release before may serve until step 4 when it is
     above every floor of A2, "Going back": the new code never ran, so it wrote nothing. Not at the checklist review and
     the requalification deploys above, which change what that release reads: there the API stays down.
  2. Read the rules that are not validated:
     `psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -c "SELECT conrelid::regclass AS table_name, conname,
     pg_get_constraintdef(oid) AS rule FROM pg_constraint WHERE NOT convalidated ORDER BY 1, 2;"`
  3. Find the rows that break a rule: `SELECT id FROM <table> WHERE NOT (<what stands in its CHECK>);`, with the table's
     own key where it has no `id`. A rule that comes to NULL holds, so this finds exactly the failing rows. Run it for
     every rule of step 2: PostgreSQL names only the first one that fails.
  4. Take the rows to the owner: which code wrote them, and what is true of them. A new migration file does not help this
     database, because it would run after the file that fails. Then stop every instance, take a backup (section 10), keep a
     copy of the whole old rows, and correct them in one transaction: `BEGIN`, the correction, the queries of step 3, and
     `COMMIT` only when they find no row, else `ROLLBACK`. Start the new instance, which runs the file again. A later file
     of this kind can stop it in the same way.
  A foreign key that such a file validates (`V202611041533`) fails with 23503 instead. The steps are the same, but step 3
  looks for the rows whose reference has no target.
- **The processor at start-up:** each API instance retries the processor self-probe every 5 s for about a minute
  before it records a PROCESSOR pause and runs without a worker. The worker then starts by itself, with no restart,
  within a minute of the first processor probe of that instance that passes; the log says `this instance now
  processes`. That probe is the re-run of an incomplete one, within a minute, or else the next sweep, about 5 minutes
  plus the sweep's own run. No compose file here starts the API; a deployment that does starts the processor first
  (`depends_on`) so the probe passes within that minute.
- **The spool** (`app.survey.media.spool-dir`, on tmpfs or a volume outside backups): each instance keeps its bodies
  in a subdirectory named by its instance id and locks it while it runs, so instances may share the directory; set
  `app.survey.media.instance-id` per instance when its logs should name it across restarts.
- **Agreements before a rollback below E05-S11** (E05-S11 spec S11-D9; SV-366): since E05-S11 staff record how an
  agreement was signed on paper, and a manager decides on that record. Code older than E05-S11 cannot load an agreement
  whose version holds such a decision, or a refusal for one of the two reasons that came with it (`RECORD_WRONG`,
  `OWNER_DENIED`): its detail and every command on it answer 500, and so does every page of the agreement list and every
  read of listings that includes it. Count once every instance has stopped. This must answer 0, otherwise roll forward:
  `psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -c "SELECT count(*) FROM brokerage_agreement_versions WHERE
  activation_decision IS NOT NULL AND (paper_outcome IS NOT NULL OR activation_refusal_type IN ('RECORD_WRONG',
  'OWNER_DENIED'));"`
  A paper record that nobody has decided on yet does not count: the older code reads that agreement, but it cannot
  activate it nor end its waiting time, so both wait until the slice is deployed again. The columns stay; they do not
  disturb the older code.
  The older code also has the landlord's online path that E05-S11 closed: it mails the landlord when an agreement is sent
  or activated, takes answers on the website, and has no `app.brokerage.owner-online-answers`. Before it starts:
  1. Set `BROKERAGE_OWNER_SENDING_ENABLED=false`, which stops the sending.
  2. Close the landlord's path at the proxy, or a landlord can still answer a version that already waits: in the Caddyfile
     (`docker/test-env/Caddyfile`, section 10), as the first line of the API host's block,
     `respond /api/v1/me/brokerage-agreements* 404`; then recreate the proxy alone:
     `sudo docker compose $F up -d --no-deps --force-recreate caddy`. Now, and again once the older API runs,
     `curl -s -o /dev/null -w '%{http_code}' https://<API host>/api/v1/me/brokerage-agreements` answers 404, not 401.
     Leave the line there as long as the older API runs: a restarted proxy reads the file again. `build-api-image.sh`
     refuses a checkout with a changed file, so build the next image from a second, clean clone.

  Nothing stops the mail of an activation, so activate nothing until the slice is deployed again. The 7 days of a version
  that waits run on meanwhile and staff cannot record its paper; when they are over, the Sale opens a new draft. Once the
  new API runs, take the line out of the Caddyfile, recreate the proxy the same way and give
  `BROKERAGE_OWNER_SENDING_ENABLED` its former value: while it is false no draft can be locked for signing. Then count the
  versions a landlord confirmed on the website all the same:
  `psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -c "SELECT count(*) FROM brokerage_agreement_versions WHERE
  status = 'OWNER_CONFIRMED' AND paper_outcome IS NULL;"`
  Such a version has no paper record and cannot be activated: a manager refuses the activation, and the Sale opens a new
  draft, locks it for signing and records the paper. Left alone it lapses after 14 days.
- **The photo permission before a rollback below E05-S9b** (E05-S9b spec S9b-D2, section 10): since E05-S9b staff record
  that an owner withdrew the permission for the photos of the inside, of the outside or of both.
  1. Code older than E05-S9b does not read the two dates of an agreement, so it answers a photo item that the owner
     withdrew on again: to the staff page, to the review of a listing and to the photo upload.
  2. List the agreements concerned once every instance has stopped. The list holds ids and dates only, never how or by
     whom the owner's word came (brokerage-agreement BR-17):
     `psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -c "SELECT a.id, a.unit_id, a.interior_photos_withdrawn_on,
     a.exterior_photos_withdrawn_on FROM brokerage_agreements a WHERE a.status IN ('DRAFTING', 'AWAITING_CONFIRMATION',
     'ACTIVE', 'SUSPENDED') AND EXISTS (SELECT 1 FROM brokerage_agreement_photo_consent_withdrawals w WHERE
     w.agreement_id = a.id) ORDER BY a.id;"`
  3. When the list is not empty, three things keep those photos off while the older code runs. Set
     `APP_LISTING_MEDIA_UPLOADENABLED=false` on every instance, so that no photo is added on the wrong answer. Take no
     review decision on a listing of a listed unit, because the review page shows its photos as allowed. And photo
     publication is off and no public copy is left before the older code starts: the entry "Public photo copies before a
     rollback below E06-S14" above, which is due before this rollback with an empty list too, because the older code neither
     knows a copy nor reads a withdrawal.
  4. The columns, the table and the records stay. A withdrawal that an owner reports meanwhile is written down, and
     recorded after the next deploy with the date the owner said it. Nothing else is needed then: the new code answers the
     items off again.
- **The two dates of the photo permission against the records** (E05-S9b spec S9b-D1, S9b-D2): the row of an agreement
  holds, for the inside and for the outside, the latest day an owner withdrew the permission; the records hold every
  withdrawal. The dates decide the answer, the records say why. Run this after the deploy of `V202612271000` and
  `V202612271001`, after a restore of the database, and after any correction by hand. It only reads, ended agreements
  too, and shows ids and dates only. The dates are private as well (brokerage-agreement BR-17): the list goes into no
  pull request, issue or chat.
  `psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -c "SELECT a.id, a.unit_id, a.interior_photos_withdrawn_on,
  r.interior_in_records, a.exterior_photos_withdrawn_on, r.exterior_in_records FROM brokerage_agreements a
  LEFT JOIN (SELECT agreement_id,
  max(reported_on) FILTER (WHERE withdrawal_type IN ('INTERIOR', 'BOTH')) AS interior_in_records,
  max(reported_on) FILTER (WHERE withdrawal_type IN ('EXTERIOR', 'BOTH')) AS exterior_in_records
  FROM brokerage_agreement_photo_consent_withdrawals GROUP BY agreement_id) r ON r.agreement_id = a.id
  WHERE a.interior_photos_withdrawn_on IS DISTINCT FROM r.interior_in_records
  OR a.exterior_photos_withdrawn_on IS DISTINCT FROM r.exterior_in_records ORDER BY a.id;"`
  It must answer no row. After a restore that says only that the two agree: a withdrawal recorded after the backup is
  gone from both. Record it again with the date the owner said it, and until then do the three things of step 3 of the
  entry above for the unit of that withdrawal; the third, photo publication off, holds for every unit. The server
  writes a date and its record in one transaction, so a row here comes from a write outside the server or from an
  incomplete restore. Change nothing by hand; take the list to the owner. Where the date on the agreement is missing or
  earlier than the one in the records, the server may answer photos on that the owner withdrew: until it is settled, do
  the three things of step 3 of the entry above. Where it is later, or has no record, the photos may be off without a
  record that says why.
- **The photo permission while a version older than E05-S9b runs beside a newer one** (read from the code, not run).
  Section A rules it out: one instance, the old one stopped first. If it happens all the same:
  - The new instance applies the two migrations as it starts. Each waits at most 5 s for its lock on
    `brokerage_agreements` and holds it for a moment; without the lock the start fails and is tried again. The older
    instance goes on working with the new columns and the new table there.
  - The older instance writes neither the dates nor the records, and it takes nothing away: its save of an agreement names
    only the columns it knows, and an agreement it opens has no date, which is right. Both versions check the same row
    version, so neither overwrites a change of the other that it has not read.
  - The older instance has no call that records a withdrawal, and it answers a withdrawn item on, as after a rollback:
    to the staff page, to the review of a listing and to the photo upload. In the history of the agreement it shows the
    withdrawal as `OTHER`. The event of a withdrawal may be delivered by it. It does not know the public copies of the
    photos, so then only the listing job of the newer instance has them removed.
  - So stop the older instance. No date and no record has to be corrected afterwards; the statement of the entry above
    shows that. Then list the agreements with the statement of step 2 before a rollback, whenever their withdrawals
    were recorded, and look again at the photos that were added, and at the reviews that were decided, for their units
    while the older instance ran. Look at the public copies of the listings of these units too, a few minutes after the
    older instance stopped: `scripts/ops/listing-image-addresses.sql` (section 18) prints nothing for a listing whose photos
    are all withdrawn. A line that stays needs section 18.
  - The fee names are another rule of the same slice (brokerage-agreement BR-8, E-16). The older instance still proposes
    the four old English names and lets a version with one be locked and activated. The newer one refuses to activate a
    version that was locked so: a manager refuses it once its paper is recorded, or it lapses. The Sale then opens a new
    draft and writes the name in Vietnamese. One that was activated keeps the name until a new version or the end of the
    agreement.
- **Agreements of a landlord record before a rollback below E05-S12** (E05-S12 spec S12-D14): since E05-S12 an agreement
  can belong to a landlord record of the intake instead of an account. Older code cannot load such an agreement: its
  detail, every page of the agreement list and every read of listings that includes it fail. Count once every instance
  has stopped. This must answer 0, otherwise roll forward:
  `psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -c "SELECT count(*) FROM brokerage_agreements WHERE owner_party_id IS NOT
  NULL;"` The column stays; it does not disturb the older code.
- **The staff phone read before the paper path is turned on** (property-create paper-owner spec 7.5; SV-353), and every
  quarter after that. Its switch: section C4.
  1. How many accounts there are, and how many have a `username` and no `phone_key`:
     `psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -c "SELECT count(*), count(*) FILTER (WHERE phone_key IS NULL AND username
     IS NOT NULL AND deleted_at IS NULL) FROM users;"`
  2. How long the read takes for one number and for 250. The numbers are made up, +84 and nine digits that begin with
     00. Never put in a real one:
     ```
     for numbers in 1 250; do psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -c "EXPLAIN (ANALYZE)
     SELECT u.phone_key FROM users u
     WHERE u.phone_key = ANY(ARRAY(SELECT '+84' || lpad(n::text, 9, '0') FROM generate_series(1, $numbers) n))
       AND u.deleted_at IS NULL
       AND EXISTS (SELECT 1 FROM user_roles ur JOIN roles r ON r.id = ur.role_id
                   WHERE ur.user_id = u.id AND r.name IN ('SALE', 'SALE_LEADER', 'SALES_MANAGER', 'LISTING_REVIEWER',
                         'ADMIN', 'SUPER_ADMIN', 'EMPLOYEE', 'MANAGER', 'LEADER'))
     UNION
     SELECT '+84' || right(regexp_replace(u.username, '[^0-9]', '', 'g'), 9) FROM users u
     WHERE u.phone_key IS NULL AND u.username IS NOT NULL AND u.deleted_at IS NULL
       AND right(regexp_replace(u.username, '[^0-9]', '', 'g'), 9)
           = ANY(ARRAY(SELECT lpad(n::text, 9, '0') FROM generate_series(1, $numbers) n))
       AND EXISTS (SELECT 1 FROM user_roles ur JOIN roles r ON r.id = ur.role_id
                   WHERE ur.user_id = u.id AND r.name IN ('SALE', 'SALE_LEADER', 'SALES_MANAGER', 'LISTING_REVIEWER',
                         'ADMIN', 'SUPER_ADMIN', 'EMPLOYEE', 'MANAGER', 'LEADER'));"; done
     ```
  3. Compare with the limits the hub keeps under SV-353. The path stays off until the numbers are below them. Once the
     path has been on, a number above them is reported under SV-353 the same day; turning the path off does not settle it.
- **`LISTING_EVALUATION_CHUNK_FAILED` in several runs in a row** (SV-353): a read that the listing check depends on
  fails. The WARN line names only the class of the error, so look at the database and at the errors of the other modules
  at the same time.
- **The listing job after a rollback** (listing-publish E06-S7c spec section 10): on a server rollback below E06-S7c,
  before it is deployed again, delete every `listing_public_fingerprints` row: the fingerprints of the rollback
  period are stale, and the next run then signals every listing with a publication row once. The lease table needs
  nothing.
  The same step follows a rollback below E07-S3. That code does not know `visited_on` (`V202612121000`): a row it changes
  keeps the old date, so the next run could take a page without the date for one that shows it, and signal nothing. Delete
  after the last older instance has stopped and before the first new one starts:
  `psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -c "DELETE FROM listing_public_fingerprints;"`
  Then this must answer 0:
  `psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -c "SELECT count(*) FROM listing_public_fingerprints;"`
- **Pause and urgent unpublish after a rollback** (listing-publish E06-S8 spec section 5.5): code older than E06-S8 has
  no command that leaves Paused or Urgently unpublished (its put live answers `reasons.LISTING_STATE`). Such a listing is
  off the website and stays off until it is resumed or reinstated after the next deploy of the slice, so a rollback may
  leave it as it is. Resume or reinstate one only when its own reason is over, never for the rollback: that can put it on
  the website again. (This replaces the advice of that spec section to do it before the rollback.) Code from E06-S9 on
  archives them with the agreement's end or by a person. The two tables `listing_pauses` and `listing_takedowns` stay;
  nothing reads them in the older code.
  Once every instance has stopped, keep the answer of this read, to tell the Sale who ask why they cannot resume:
  `psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -c "SELECT code, state FROM listings WHERE state IN ('PAUSED',
  'URGENTLY_UNPUBLISHED') ORDER BY state, code;"`
  Their records are still open when the slice is deployed again, and they can then be resumed or reinstated as before. So
  they need no step of their own at that deploy, but the fingerprints do ("The listing job after a rollback" above), and
  below E06-S7 the publications too ("The public read after a rollback" below).
- **The archive and the takedown mark after a rollback** (listing-publish E06-S9 spec section 5.5): code older than
  E06-S9 reads `ARCHIVED` as before and never reads `listing_archives` or `listing_takedown_handlings`, but it does not
  refuse an approval of a marked listing. Before the rollback, list the open marks with
  `scripts/ops/listing-open-takedown-marks.sql` (read-only): every takedown neither reinstated nor handled, whatever the
  state of its listing, because a listing whose agreement ended carries its mark before its archive is stored. Hold the
  reviews of the later listings of those units until the slice is deployed again, and run the file again before every
  approval meanwhile: the older code can still take a listing down, and a new later listing can appear. Rolling forward needs
  nothing, and the job's next run stores the archives the older code left effective only.
- **Listing photos before a rollback below E06-S11** (listing-publish E06-S12 spec section 5.10; SV-386): code older than
  E06-S11 cannot read the history actions `PHOTO_ADDED` and `PHOTO_REMOVED`, and it submits a revision without looking at
  its photos. Turn uploads and processing off first (`app.listing.media.upload-enabled` and
  `app.listing.media.processing-enabled` false on every instance), so that nothing is added after the count. The rollback
  is allowed only while no photo row exists; a photo removed from a revision keeps its row. This must answer 0, otherwise
  roll forward:
  `psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -c "SELECT count(*) FROM listing_photos;"`
- **Listing photos before a rollback below E06-S12** (the same section; SV-393): code of E06-S11 cannot read the statuses
  `READY`, `REJECTED` and `FAILED`, and it never deletes the source that a `RECEIVED` photo still has in the quarantine.
  Turn uploads and processing off first, as above, and count once every instance has stopped: with processing off the
  sweep still ends a photo as `FAILED` that has waited 50 minutes. The rollback is allowed only while no photo row holds
  one of the four. This must answer 0, otherwise roll forward:
  `psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -c "SELECT count(*) FROM listing_photos WHERE status IN ('RECEIVED', 'READY',
  'REJECTED', 'FAILED');"`
  In both cases the columns, the tables `listing_photo_jobs` and `listing_photo_variants` and the wider checks stay: they
  do not disturb the older code.
- **Listing photos before a rollback below E06-S13** (listing-publish E06-S13 spec section 5.10): older code cannot read
  the history action `PHOTOS_ARRANGED`, the return reasons `PHOTO_NOT_ACCEPTED` and `PHOTO_OUTSIDE_CONSENT` or a decision
  under checklist version 2. It does not know the mark of a photo that may not be used again either, so it would take the
  bytes of a marked photo once more, also when a Sale set the mark by a removal and no decision was written. Count once
  every instance has stopped. A rollback below E06-S12 or E06-S11 needs this count too, beside its own. This must answer
  0, otherwise roll forward:
  `psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -c "SELECT (SELECT count(*) FROM listing_history WHERE action =
  'PHOTOS_ARRANGED') + (SELECT count(*) FROM listing_revision_reviews WHERE checklist_version > 1 OR change_reasons LIKE
  '%PHOTO_%') + (SELECT count(*) FROM listing_photos WHERE barred_at IS NOT NULL);"`
  The columns and the tables `listing_media_health` and `listing_photo_read_counts` stay.
- **One version before listing photo uploads are turned on** (the same section; SV-393): before
  `app.listing.media.upload-enabled` is turned on in production, or on any further deployment, every instance runs
  E06-S13 or a later version. An older instance asks neither for the health of the intake nor for the mark of a photo.
  Staging-local, where uploads are on already, runs one API instance.
- **The health of the listing photo intake** (listing-publish E06-S13 spec sections 5.5 and 5.10): the one row of
  `listing_media_health` says for every instance whether listing takes photos. While it does not, a new photo and an
  upload answer 503 `MEDIA_INTAKE_PAUSED`; reading, removing, ordering, submitting and reviewing go on. In an incident
  read the row first:
  `psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -c "SELECT * FROM listing_media_health;"`
  - `intake_paused_since` and `pause_reason` are set together while the intake is paused. The pause has an ERROR line,
    `Listing takes no photos now: the intake is paused (<reason>)`, in the log of the instance that wrote it.
  - `last_sweep_ok_at` empty or older than 10 minutes closes the intake too, with no reason and no such line: no sweep
    came to its end. Look for the ERROR line `The sweep of the listing photos broke off at the ...`, or for instances
    that do not run.
  - `failure_seq` counts the failures and `last_failure_at` dates the last one; `last_probe_ok_at` is the last probe that
    passed, `last_worker_beat_at` the last sign of the photo run.
  - `NOT_STARTED`: no clean sweep has ended since the row was made.
  - `STORE`, `SCANNER`, `PROCESSOR`: the probe of that service got a wrong answer, or twice in a row none. The WARN line
    `The <name> probe of the listing photos did not pass (<result>)` says which.
  - `WORKER_STALE`: a photo waits for its check and nothing has worked on one for 10 minutes.
  - `PROCESSING_OFF`: `app.listing.media.processing-enabled` is false. No sweep opens the intake while it is.
  - `DELETION_OVERDUE`: an object that should be gone could not be deleted in time, a source of the quarantine after 60
    minutes or a copy of the media bucket after 24 hours; the ERROR line counts both. With the ERROR line `The sweep of
    the listing photos keeps ... copies` beside it, the safety stop holds the copies back: section E1.
  - The row holds one reason, the newest. A sweep names the first it finds of `DELETION_OVERDUE`, `PROCESSING_OFF`,
    `STORE`, `SCANNER`, `PROCESSOR` and `WORKER_STALE`, so when that one is mended the next sweep may name another.
  - Only a clean sweep opens the intake again: it came to its end, nothing was overdue, every probe passed and nothing
    failed since it began. A sweep runs 10 seconds after an instance starts and then every 5 minutes, so mend the cause
    and wait for `Listing takes photos again: a clean sweep ended the pause`. Never edit the row by hand: an intake
    opened that way takes photos that nobody can check, store or delete.
- **A copy of a listing photo that could not be deleted** (the same sections): what to do after an ERROR line with
  `DELETION_OVERDUE` that counts a copy. The pause for a copy ends by itself once the photo's id is older than 48 hours,
  whether the copy is gone or not. A source needs none of this: it keeps the pause until it is gone. **Not while the sweeps
  log `The sweep of the listing photos keeps ... copies`:** then the database is in doubt and these copies may be good
  photos. Delete nothing by hand and go to section E1, unless its step 4 sent you here.
  1. Take the newest of these ERROR lines, and compare its count of copies with the deleted copies that the INFO lines of
     the later sweeps report (`The sweep of the listing photos ended ...`). A new ERROR line comes when a count grows,
     but not when one copy goes and another comes in the same sweep: the number only says that there is something to look
     for.
  2. When a copy was not deleted, or it is not clear, list the keys of the media bucket
     (`app.listing.media.s3.media-bucket`) outside `health/`, and find those that this answer does not hold:
     `psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -c "SELECT concat_ws('/', photo_id, attempt, variant) AS key FROM
     listing_photo_variants ORDER BY key;"`
  3. Delete by hand those whose photo id, the first part of the key, is older than 48 hours (ids sort by the time they
     were made). The younger ones are the sweep's; a run may be writing one of them now, before its row exists. The
     search ends with the list of the bucket, not with the number of the line.
- **The public read after a rollback** (listing-publish E06-S7 spec R-7, E06S7-D19; SV-339): on a server rollback below
  E06-S7, the older code never writes `listing_publications`, so a later put live or change leaves its rows stale; and
  the outbox rows of the consumer `listing-unit-advertising` (E05's unit advertising event) go `DEAD` with
  `NO_CONSUMER`, because the older code does not subscribe it (section 11). Before this slice or a later one is
  deployed again:
  1. Never run an old and a new instance together, at the rollback or at the deploy after it: the public read may serve
     a revision the old instance replaced (SV-338 section 2). No instance of E06-S7 or later runs during steps 2 to 4.
  2. Delete every publication row; its `listing_publication_fees` rows go with it by the cascade. Each listing then
     answers 404 on the public path until its next put live, or its next resume or reinstatement to Published (E06S7-D4,
     E06S8-D7); the listings themselves stay:
     `psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -c "DELETE FROM listing_publications;"`
  3. Settle the `DEAD` rows of the consumer. A row of it still `PENDING` goes `DEAD` once it was due for 5 minutes with
     the older code running, so run this after that wait and list again (`scripts/ops/outbox-dead-list.sql`, section
     11). The consumer reads the current state, so deleting them loses nothing; they are the only rows deleted, those
     of other consumers and other statuses stay:
     `psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -c "DELETE FROM outbox_events WHERE status = 'DEAD' AND consumer =
     'listing-unit-advertising';"`
     Once the consumer exists again, requeueing them instead is possible with
     `scripts/ops/outbox-requeue-dead-consumer.sql` (`-v consumer=listing-unit-advertising`, section 11). Then `dead_rows`
     in step 4 is not 0 before the deploy: it must be the number of the rows kept for this, and 0 after the requeue.
  4. Check before the deploy; all three must be 0 (`dead_rows` as step 3 says when its rows were kept):
     `psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -c "SELECT (SELECT count(*) FROM listing_publications) AS publications,
     (SELECT count(*) FROM listing_publication_fees) AS fees, (SELECT count(*) FROM outbox_events WHERE status =
     'DEAD' AND consumer = 'listing-unit-advertising') AS dead_rows;"`
  After the deploy the public path answers 404 for every listing until its next put live, resume or reinstatement; the switch
  `app.listing.public-read.enabled` (`LISTING_PUBLIC_READ_ENABLED`) is the owner's and stays as it was.
- **The free hours of a listing after a rollback** (listing-search E07-S9 spec section 5.5): code older than E07-S9 does
  not know the feature "free hours" of a revision and of its publication (the column `feature_flexible_hours` of
  `listing_revisions` and `listing_publications`). A rollback needs no count, no deletion and no other step first: the older
  code reads and writes both tables as before, and the column stays.
  - Every row the older code inserts reads "no" for the feature: a publication it puts live, and a revision it starts or
    copies, also from one that has the feature. A row it only updates keeps its value, a saved draft included.
  - So a choice can be lost, but no wrong claim appears: the public pages then say nothing about the hours of that
    listing.
  - Once the new code is back, a publication gets the choice again at the next put live of a revision that has it. A draft
    started or copied in between does not have it: staff tick the feature again on that draft before they submit it.

## 8. Auth identifier backfill (auth-email-access spec 5.3, 8)

Both scripts are read-only, print counts only and run in a `READ ONLY` transaction.

- `psql "$DATABASE_URL" -f scripts/ops/auth-identifier-preflight.sql` before the release (O-1), also on the old schema. The
  counts are indicative; the rehearsal on a restored copy with the release bootJar decides (O-1b).
- Run the preflight again once the old server has stopped, and keep that `row_hash`: `last_login` is part of the hash, so one
  taken while the old server still answers cannot match.
- `psql "$DATABASE_URL" -f scripts/ops/auth-identifier-verify.sql` after the migration (O-3), before traffic reaches the new
  server: a sign-in moves the hash and a new account moves the counts. It exits non-zero if the backfill is not recorded, if
  rows hold values and no key exists, if a deleted row holds a key, if a key differs from its email or if a canonical value is
  shared with a key. Compare `row_hash` with that preflight, and `emails_keyed`, `phones_keyed` with the log line
  `auth.backfill.identifier-keys`.
- If rows hold values and no key was written, the migration did not run or did not take: stop (spec 7.5).
- The rehearsal times every file: `V202611051000` above all, which holds an ACCESS EXCLUSIVE lock on `users` through the
  rebuild of the partial `idx_users_email`, and the backfill, whose two passes touch every index of `users`. Note the size
  of `users` before and after.
- After the verify, `VACUUM ANALYZE users`: the backfill leaves dead rows, and `email_key` and `phone_key` have no statistics.

## 9. Auth mail through Brevo SMTP (auth-email-access spec 5.6, O-2)

Every auth mail leaves through `EmailService` on the one `spring.mail.*` sender: the sign-up code, the bind code, the reset
mail, the reset confirmation, the email-changed notice, the notices to owners and the notices of new work to staff. No code or template names the provider, so Brevo is a
configuration change. Local and E2E runs stay on Mailpit (`scripts/dev/run-e2e-auth-api.*`).

Templates without secrets: `scripts/ops/env/brevo-staging.env.example` and `brevo-production.env.example`. Set the values in
the deployment system of the environment, not in a file: this repository is public. `<ref: name>` is the name of a secret
store entry. The names are proposals, so keep the ones your store uses and record those, never the values.

**Before these steps:** a Brevo account owned by Sunvibe with transactional sending on, `sunvibe.vn` authenticated and
`services@sunvibe.vn` set up as a sender (hub rollout plan, section 2.3). Without them a mail the relay accepts may never
arrive. Turn on two-factor sign-in for that account as well.

**Fill in the values, once per environment:**

1. Set every line of the template that has no placeholder. `MAIL_HOST` first: unset, it falls back to another provider, and
   the login and key go there. `MAIL_STARTTLS` stays `true`: it makes TLS mandatory before the login is sent.
2. In Brevo, open Settings > SMTP & API > SMTP. Copy the login exactly as the page shows it into the entry behind
   `MAIL_USERNAME`. It can be the account email or an address ending in `@smtp-brevo.com`, so do not guess it. It is not
   `MAIL_FROM`: the login opens the relay, the sender is what the recipient sees.
3. On the same page generate an SMTP key named after the environment. Brevo shows it once. Paste it straight into the entry
   behind `MAIL_PASSWORD`, never into a chat, a terminal or a PR. An API key does not work here. Staging and production
   each get their own key. Confirm in Brevo what one key can reach: on a shared account a leaked staging key could send as
   `services@sunvibe.vn` and spend the production quota, so prefer a separate account for staging, or guard the staging
   entry like the production one.
4. Staging: set `AUTH_FRONTEND_BASE_URL` and `APP_CORS_ALLOWED_ORIGINS` to the real staging origin, https, no path, no
   trailing slash, the two equal. Production: `AUTH_FRONTEND_BASE_URL=https://www.sunvibe.vn`, and leave
   `APP_CORS_ALLOWED_ORIGINS` unset. `application-prod.yml` holds that allow-list, so a staging URL copied here stops the
   start-up instead of sending reset links to staging.
5. Set `AUTH_MAIL_MAX_PER_HOUR`: turn the limit of the plan into an hourly figure, subtract other traffic on the account and
   a reserve, and divide by the most processes planned. The counter resets on restart and does not replace the quota view
   in Brevo. This is the rule for as long as `ACQUISITION_WORK_NOTICE_ENABLED` is off.

   Before that switch is turned on (e-mail to staff about new work; these notices have a share of their own in the figure):
   - `AUTH_MAIL_MAX_PER_HOUR` is at least 50 for each process, and the plan carries the sum of the processes.
   - Sign-up mail is limited first: sign-up is closed at the server, or has a daily limit.
   - A person is named who watches the month's use in Brevo.
   - The version one could step back to already knows staff notices ("Stop staff notices" below).
   - By hand, on staging with a mail catcher and a figure of 50: one run, each of the three texts read, and each link
     opened, signed in and signed out. On a mail received from the real sender, SPF, DKIM and DMARC pass and its links
     are the plain links of the web app: link tracking is off in Brevo.
6. In Brevo, confirm `Never store previews`, the log retention and who can read the logs. A stored preview shows the reset
   code and link together.
7. Restart every instance, then run the smoke test below.
8. Once the smoke test passes, delete any earlier sender credential from the store and revoke it at its provider, and record
   the date in the hub issue register. It is never a fallback. An earlier credential that may be exposed does not wait for
   this step: revoke it now, as in Rotate the key.

**The start-up stops on** (measured on the bootJar, profile `prod`):

| Mistake | Message |
|---|---|
| Base URL outside the allow-list: a staging host without `APP_CORS_ALLOWED_ORIGINS`, a staging URL in the production template, or the staging template with its two frontend lines left as written | `app.auth.frontend-base-url is not in app.cors.allowed-origins` |
| `AUTH_MAIL_MAX_PER_HOUR` is not a number | `NumberFormatException` |
| `MAIL_USERNAME` and `MAIL_FROM` both unset | `Could not resolve placeholder 'MAIL_USERNAME'` |

It also stops, before it opens the database, on the following (`DeployConfigGuard`, not measured on the bootJar). One message
names every variable at fault, never a value:

| Mistake | Message |
|---|---|
| `JWT_SECRET`, `AUTH_OTP_HASH_KEY`, `ID_CARD_CRYPTO_KEY`, `ID_CARD_CRYPTO_INDEX_KEY`, `ACQUISITION_HASH_KEY` or `DB_PASSWORD` unset or blank, or `LISTING_REPORT_HASH_KEY` set to nothing | `<variable> (<property>) is not set, or holds a placeholder` |
| One of them still holds a placeholder, `${...}` or the `<...>` of a template | the same |
| One of the keys is not base64; a quote, a space or a line break around it counts too (remove it, the key stays the same) | `... is not base64` |
| One of them, or `LISTING_REPORT_HASH_KEY`, holds a value of this repository | `... is a value of this repository for development or tests`, for the password `... for development` |
| Two of them hold the same value (each has its own), or one of them and one of these where it is set: `MAIL_PASSWORD`, `LISTING_READ_SERVICE_KEY`, `LISTING_READ_SERVICE_KEY_NEXT`, `LISTING_PAGE_SIGNAL_PRIVATE_KEY`, `ID_CARD_CRYPTO_RETIRED_KEYS`, `ID_CARD_CRYPTO_RETIRED_INDEX_KEYS`, which differ among themselves too; only `LISTING_REPORT_HASH_KEY` may equal `ACQUISITION_HASH_KEY`, which it is anyway unless set | `<variable> (<property>) and <variable> (<property>) hold the same value` |
| `dev` or `test` active together with `prod` | `the profile prod never runs together with dev or test` |

In every profile it stops on the settings of the page signal (section 17; not measured on the bootJar). These messages hold
no value either:

| Mistake | Message |
|---|---|
| One or two of `LISTING_PAGE_SIGNAL_WEB_URL`, `LISTING_PAGE_SIGNAL_KEY_ID` and `LISTING_PAGE_SIGNAL_PRIVATE_KEY` empty | `The page signal needs its three settings or none; not set: ...` |
| An address with a path, even `/`, or `http` to another host than this machine or a name without a dot | `LISTING_PAGE_SIGNAL_WEB_URL (...) must be an origin ...`, `... must use https ...` |
| A key id with another character than `a-z`, `0-9` and `-`, or over 40 of them | `LISTING_PAGE_SIGNAL_KEY_ID (...) must be ...` |
| A key that is no Ed25519 private key as section 17 makes it, the public half included | `LISTING_PAGE_SIGNAL_PRIVATE_KEY (...) must be an Ed25519 private key, PKCS#8 DER in base64` |

Of two variables with one value, change the one that comes first here:

1. `JWT_SECRET` or `AUTH_OTP_HASH_KEY`: nothing stored needs the old value. The same holds for a service key,
   which is changed in the web app too, and for `MAIL_PASSWORD`, which is changed at the mail provider first. When
   `LISTING_READ_SERVICE_KEY` takes the value of `LISTING_READ_SERVICE_KEY_NEXT`, empty the latter.
   `LISTING_PAGE_SIGNAL_PRIVATE_KEY` is changed as section 17 says, the web app first.
2. The database password: in the database first (`\password <user>` in `psql`, so that it is in no command line), then in
   `DB_PASSWORD` and `POSTGRES_PASSWORD`. The container reads the latter only for an empty volume.
3. `LISTING_REPORT_HASH_KEY` alone, or `ACQUISITION_HASH_KEY` together with a report key that holds the same value. Keep the
   old key in the secret store: the hashes already in the listing reports and the consent records need it.
4. An ID card key, a retired one included, only by section 15, or the stored numbers can no longer be read. When both
   variables hold ID card keys, put back what the env file of the last start that worked holds, then make the change of
   section 15 again: the API never starts with one of them in two places.

Give the API its database password in `DB_PASSWORD` only, the one these checks read: not in
`SPRING_DATASOURCE_HIKARI_PASSWORD` and not inside `DB_URL`. `POSTGRES_PASSWORD` of the test environment is the same
password for the database container.

A `JWT_SECRET` that is not base64 or is under 32 bytes stops it in every profile: `JWT_SECRET (app.jwt.secret) must be base64 of at least 32 bytes`.

**It starts and then fails or misleads:**

| Mistake | Result |
|---|---|
| `MAIL_USERNAME` or `MAIL_PASSWORD` unset | Sends fail at sign-in to the relay: `class=MailAuthenticationException` (measured). A `<ref:>` left in place should fail the same way (not run) |
| `MAIL_FROM` empty | Every send fails: `class=MailParseException` on sign-up, `class=AddressException` on the reset mail (measured) |
| `MAIL_FROM` unset | The SMTP login becomes the sender (measured) |
| `AUTH_FRONTEND_BASE_URL` and `APP_CORS_ALLOWED_ORIGINS` both unset on staging | Reset links point at production (measured) |
| `MAIL_STARTTLS=false` | The client never asks for TLS, even from a server that offers it: the login goes in clear to any server that takes AUTH first (measured) |
| `MAIL_HOST` unset | `application.yml` sends the login and key to `smtp.gmail.com` (read from the configuration, not run). It shows as `MailAuthenticationException`: fix the host first, then replace that key as exposed (see Rotate the key) |
| `AUTH_MAIL_MAX_PER_HOUR` unset | 300 per hour (read from the configuration) |

A sender that fails gives sign-up and bind a 503, but recovery still answers 200: a broken recovery shows only in the log
and the audit table.

**Smoke test, after every change of these values, of the Brevo account or of the plan.** One sign-up and one recovery to a
test mailbox, 60 s apart at least for recoveries of one address (five a day), because a failed recovery still starts the
cooldown. Both mails must come from `services@sunvibe.vn`. Then, without clicking, read the raw reset mail. It is
quoted-printable, so decode it first: `=3D` is `=`, and a line ending in `=` continues on the next one. The `href` must start
with the real web origin of this environment, taken from the environment record and not from the variable (production:
`https://www.sunvibe.vn`), then `/reset-password#token=`. Any other host is a stop: O-2 is not passed, and a click would hand
the token to that host. Keep only the URL without its fragment as evidence. Then read the log for the signals below, and count
the audit failures in a `READ ONLY` transaction. The rows hold IP addresses and user agents, so they never go into evidence:

```sql
SELECT count(*) FROM auth_audit_events WHERE details LIKE '%SEND_FAILED%' AND occurred_at > now() - interval '1 hour';
```

| Signal | Meaning |
|---|---|
| `auth.mail.sent`, but nothing in the mailbox | The relay took it: read the transactional log in Brevo (sender, domain, blocked, deferred) |
| `auth.mail.failed ... class=MailAuthenticationException` | Wrong or revoked SMTP login or key, or a wrong `MAIL_HOST` |
| `auth.mail.failed ... class=MailSendException` | The relay refused or stayed silent, could not be reached, or failed the TLS check |
| `auth.mail.refused reason=budget` | `AUTH_MAIL_MAX_PER_HOUR` is spent on this process; check for abuse before raising it (spec R-7) |
| `auth.mail.refused reason=bulkhead` | Four sends are busy (spec R-6, SV-123) |
| `auth.mail.queue-full` | The mail queue is full: a recovery mail or confirmation was lost, or a notice run was skipped |
| `auth.mail.notice-given-up` | A notice (to an old address, to an owner or to staff) was dropped after its retries |
| `auth.mail.staff-held` | Staff notices wait for their share or for a free place among the sends. The lead list shows the work. When `reason=share` lasts, count the `auth.mail.sent` and `auth.mail.failed` lines of the hour by kind: if few are `staff-notice`, go on as for `reason=budget` |
| `auth.mail.staff-dropped` | Staff notices were dropped unsent: too old, or the account can get none any more. The lead list shows the work. For `reason=age` look for the `auth.mail.staff-held` lines before it |
| `auth.mail.staff-off` at the start | `AUTH_MAIL_MAX_PER_HOUR` is so low that no staff notice leaves this process |
| `EMAIL SEND_FAILED` in `auth_audit_events` | A reset mail or a reset confirmation was lost; the user saw a normal answer |

A silent relay cost 5 s when measured, and 10.6 s when it stopped after the message body. These are samples, not a ceiling: a
slow relay has no hard bound, and sign-up and bind hold a database connection meanwhile (spec R-6).

While diagnosing, never set `mail.smtp.ssl.trust`, which switches off the certificate checks, nor `mail.debug` in a shared
environment, which can write the mail to the log.

**Stop staff notices.** Turning the switch off stops new notices, not those already queued. To stop these too, and always
before a step back to a version that does not know staff notices: set `ACQUISITION_WORK_NOTICE_ENABLED=false`, restart every
instance and make sure that none of the old ones runs any more, then run the statements below. A running instance may still
send the few notices it has already taken, and a send that fails while the statements run writes its row again: run the
first one once more after a minute. For a step back, stop every instance, run the statements with none running, and only then
start the older version.

```bash
psql "$DATABASE_URL" -v ON_ERROR_STOP=1 <<'SQL'
DELETE FROM auth_email_notifications WHERE kind IN ('LEAD_ASSIGNED', 'SURVEY_REVIEW_WAITING', 'LEAD_UNASSIGNED');
UPDATE owner_lead_work_notice_state SET covered_until = NULL;
SQL
```

The second statement makes the notices start anew when they are turned on again: the work of the time between is not
announced.

**Rotate the key.** Planned: generate a new key in Brevo, replace the value of the secret store entry, restart every
instance, run the smoke test, delete the old key the same day, and record the date. If a key may be exposed, delete it in
Brevo first: sign-up answers 503 and recovery mail is lost until the new key is live, and that is the smaller harm.

**Check the path before there is a key.** This needs no credential and sends no mail. From the runtime of the environment
(a slim image may have no `openssl`: then from a host on the same network), look for `AUTH` in the answer:

```bash
printf 'EHLO test\nQUIT\n' | openssl s_client -quiet -crlf -starttls smtp -connect smtp-relay.brevo.com:587 \
  -servername smtp-relay.brevo.com -verify_return_error -verify_hostname smtp-relay.brevo.com
```

**Rehearse without Brevo.** A relay that demands AUTH and STARTTLS. Every value here is invented for the run: a throwaway
local PostgreSQL, invented keys of the right shape for each `<ref:>` (base64, at least 32 bytes, the two ID card keys exactly 32 and different), an
SMTP login and key that match `smtp-auth.txt`. Never an entry of a secret store, and never a shared database: the jar runs
Flyway on it and its notice job would consume real rows. Keep `certs/` outside the checkout.

```bash
# certs/: a throwaway CA, relay.crt and relay.key for DNS:localhost signed by it, smtp-auth.txt with one line login:key
docker run -d --rm --name sv-smtp-relay -p 127.0.0.1:2525:1025 -p 127.0.0.1:8026:8025 -v "$PWD/certs:/certs:ro" \
  axllent/mailpit:v1.35.1@sha256:1f1a10999bb1ff72519f4d2693b1e08d878dd90f3beeb6abb5ecf1889f960721 \
  --smtp-tls-cert /certs/relay.crt --smtp-tls-key /certs/relay.key --smtp-require-starttls \
  --smtp-auth-file /certs/smtp-auth.txt --enable-chaos
```

Start the bootJar on a template with `MAIL_HOST=localhost`, `MAIL_PORT=2525`, a numeric budget and, for staging, both
frontend lines, on a JVM that trusts the CA for this run only (`-Djavax.net.ssl.trustStore=...`, with its type and password). For an SMTP
refusal, `PUT http://127.0.0.1:8026/api/v1/chaos` with `{"Recipient":{"ErrorCode":550,"Probability":100}}`; for a silent
relay, `docker pause sv-smtp-relay`.

A rehearsal proves what Sunvibe does, not what Brevo does. Delivery, DNS, link tracking and egress from the runtime are
release evidence (spec O-2), tracked in the hub file
`docs/features/auth/auth-email-access/impl/2026-11-05-auth-email-access-brevo-evidence.md`.

## 10. Test environment on one VM (W35a)

The free test environment of hub plan `docs/rebuild/implementation/2026-11-09-w35a-test-env-plan.md`: the API and
PostgreSQL 17 on one Oracle Cloud Always Free VM (Singapore, `VM.Standard.A1.Flex`, 2 OCPU, 6 GB, Ubuntu 24.04 aarch64) at
`https://api-test.sunvibe.vn`, for the web at `https://test.sunvibe.vn`. Files: `docker/api/Dockerfile`,
`docker/test-env/compose.yaml` and `Caddyfile`, `scripts/ops/env/test-env.env.example`, `scripts/ops/test-env/`.

**Limits.** Test data only. One VM: no HA, no point-in-time recovery, and the nightly dumps sit on the same VM, so losing
the VM loses the data. Sign-up is open to anyone who finds the site (owner decision OD-1): each account leaves a real email,
a password hash, and its IP and user agent in the auth audit for 180 days, in Singapore. This does not open sign-up on
`www`. Survey photo upload is off (no store, scanner or processor runs); direct property creation is on, so visitors can
enter property data too. Production hosting and hardening Task A5 come before any real user.

**Shape.** Caddy is the only public entry (80 and 443, a Let's Encrypt certificate, http redirected to https). Every answer
of the API carries `X-Robots-Tag: noindex` and no `Server` header; Caddy's own answers (the redirect, a 502 while the API
restarts) keep `Server: Caddy` and carry no `X-Robots-Tag`, and neither is indexed. The API and PostgreSQL publish no port.
Caddy has the fixed address `172.30.0.10` on the compose network (the other containers get addresses from `.128/25` only),
and the API trusts forwarded headers from that address only (`SERVER_FORWARD_HEADERS_STRATEGY=native` and
`SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES` in the env file; change the address in both files together; never `framework`,
which trusts every client's headers). Caddy replaces a client's `X-Forwarded-For`, `-Proto` and `-Host` and drops its
`X-Forwarded-Port`, `X-Forwarded-Prefix`, `Forwarded` and `X-Real-IP`. Without those two env lines every client shares
Caddy's rate-limit bucket; `smoke.sh` checks (c) and (d) show both. Ports 80 and 443 are published on IPv4 only: on IPv6
every client would come through Docker's proxy with one address and share one bucket, so give the VCN no IPv6 and add no
AAAA record. The API runs with a fixed 1.5 GB heap touched at start and `TZ=Asia/Ho_Chi_Minh`, so the nightly auth jobs run at night in
Vietnam.

**Secrets (plan D-8).** One env file outside the checkout, `/opt/sunvibe/test.env`, owned by root, mode 600, made and
filled by `gen-secrets.sh`. The owner types the Brevo login and key at its hidden prompt in their own SSH terminal; they
never go into a chat, a file in the repo or a PR. `gen-secrets.sh --check` (key names with `filled` or `missing`) is the only
way a session looks at the file. Only the `postgres` service gets the `POSTGRES_*` values; the api service gets the whole
file, so the java process holds every value in its environment.

A session on the VM runs only the commands this section gives (firewall, first start, update, logs, backup, restore, the
first staff account, teardown; `gen-secrets.sh` never under `bash -x`, which traces the values), `docker compose ps`,
`restart` and `stop`, and checks that print no value: `free -m`, `df -h`, `timedatectl`, and
`sudo git -C /opt/sunvibe/server status` or `log`. Anything that reads the env file, a
process environment or container configuration is the owner's alone, for example `docker compose config` or `convert`,
`docker inspect` or `docker container inspect`, `env`, `printenv` or `echo $KEY` inside a container, `ps e`, `ps eww` or
`ps -E` on the VM, `cat`, `grep`, `less` or an editor on the env file, and a read of `/proc/*/environ`. Each prints values.

**Oracle.** An Always Free instance is reclaimed when its CPU, network and memory (95th percentile) all stay below 20% for
7 days. Keep the Oracle Cloud Agent's Compute Instance Monitoring plugin on, so that Oracle sees the memory; the fixed heap
keeps the VM near 45% of 6 GB. Read MemoryUtilization in the console, or `free -m` on the VM. Resize to 12 GB (Edit, shape
2 OCPU, 12 GB) when photo upload is turned on. Never create a second A1 instance: going past 2 OCPU or 12 GB of A1 in the
tenancy disables every A1 instance.

**Firewall, before Docker is installed.** Oracle's Ubuntu image keeps its rules in `/etc/iptables/rules.v4` and may reject
all but SSH. Read it; if it rejects the rest, find the line number of the `REJECT` rule of `INPUT` and insert the two rules
before it, then save:

```bash
sudo cat /etc/iptables/rules.v4
sudo iptables -L INPUT --line-numbers
sudo iptables -I INPUT <number of the REJECT line> -p tcp -m state --state NEW --dport 80 -j ACCEPT
sudo iptables -I INPUT <number of the REJECT line> -p tcp -m state --state NEW --dport 443 -j ACCEPT
sudo netfilter-persistent save
```

Never run `netfilter-persistent save` or `reload` once Docker runs: a save stores Docker's chains, a reload flushes them.
The subnet's security list in the Oracle console must allow TCP 80 and 443 as well. Traffic to a port Docker publishes is
forwarded by Docker's own chains, not through `INPUT`; what decides the exposure is those chains and the security list, so
the proof is the outside port check of step 7.

**First start.**

1. Swap for the image build: `sudo fallocate -l 2G /swapfile && sudo chmod 600 /swapfile && sudo mkswap /swapfile &&
   sudo swapon /swapfile`, then add `/swapfile none swap sw 0 0` to `/etc/fstab`.
2. Docker Engine and the compose plugin from Docker's apt repository (docs.docker.com, "Install Docker Engine on Ubuntu").
   Leave unattended upgrades on.
3. The code: `sudo git clone --branch main https://github.com/SunvibeVn/sunvibe-server /opt/sunvibe/server`.
4. The secrets: `sudo /opt/sunvibe/server/scripts/ops/test-env/gen-secrets.sh /opt/sunvibe/test.env < /dev/null` fills
   every generated key and says it left the mail login and key. The owner then runs
   `sudo /opt/sunvibe/server/scripts/ops/test-env/gen-secrets.sh /opt/sunvibe/test.env` in their own SSH terminal and types
   them. `MAIL_FROM` is `services@sunvibe.vn`: it must be a verified sender of the separate test account (owner decision
   OD-2), or the owner changes that line. It is not a secret.
5. `sudo /opt/sunvibe/server/scripts/ops/test-env/gen-secrets.sh --check /opt/sunvibe/test.env` exits 0.
6. Start, from the checkout (`API_ENV_FILE` in the env file must name the env file itself):

   ```bash
   cd /opt/sunvibe/server
   sudo scripts/ops/build-api-image.sh sunvibe-api:test-env &&
     sudo docker compose --env-file /opt/sunvibe/test.env -f docker/test-env/compose.yaml up -d --no-build
   sudo docker compose --env-file /opt/sunvibe/test.env -f docker/test-env/compose.yaml ps
   ```

   The first line builds the image from the commit, not from the files of the folder, and gives it the name the compose
   file uses only when it passes its check (section 12).

7. The smoke checks. From another machine, then within one minute from the VM itself as the second client:

   ```bash
   scripts/ops/test-env/smoke.sh https://api-test.sunvibe.vn
   scripts/ops/test-env/smoke.sh https://api-test.sunvibe.vn --second-client --resolve api-test.sunvibe.vn:443:127.0.0.1
   ```

   Every line must say `PASS`. The first run fills the login bucket of its machine's address for about a minute. From
   outside, TCP 8081 and 5432 must not connect.
8. The backup cron line below.

**Update.** `cd /opt/sunvibe/server && sudo git pull --ff-only origin main`, then steps 4 and 5 again: a key the example
gained since is added to the env file with the example's value (an `<owner>` one waits for the owner's terminal), and so
is a key removed from the file by hand, so change a value instead of removing its line. A `<generated>` key the file
lacks is refused (exit 1, nothing written), because a new value would not read the data stored with the old one. Check
with `sudo git -C /opt/sunvibe/server log -p ORIG_HEAD..HEAD -- scripts/ops/env/test-env.env.example` (the checkout is
root's, so git needs `sudo`) that the pull added that key; only then run
`sudo /opt/sunvibe/server/scripts/ops/test-env/gen-secrets.sh --new <KEY> /opt/sunvibe/test.env`. A key the pull did not
add is a lost line: the owner puts back its old value (never the example's `<generated>` line, which the script would fill
anew). Never empty the env file: an empty file is rebuilt from the example with new values. If the pull changed the
image or the start command of `postgres`, read the paragraph on it below first; if it brought `create_landlord_parties`,
do C3 first. Then the build and the `up` command of step 6. Flyway migrates at start. Every build leaves an image with
the name of its commit: once the new one runs,
`sudo docker image prune -a -f --filter "label=org.opencontainers.image.revision"` removes those no container uses (to go
back, build the old commit again, then check out `main` before the `up`, so that the compose file keeps the current
PostgreSQL image; not one from before SV-223 once an ID card number is stored, section 15).

**When the pull changed the PostgreSQL image** (`docker/test-env/compose.yaml`, always a release of version 17): the `up`
replaces the database container on the same volume, a short outage, without dump and restore. Before it, make a dump, with
`T` and `F` as in "Restore into a scratch database" below: `sudo $T/backup-db.sh $F`, and go on only when it prints
`wrote ...`. After it, `sudo docker compose $F exec -T postgres postgres --version` names the new release.

From 17.6 to 17.12 (release notes of 17.7 to 17.12, read 2026-12-23) a database that only our migrations and scripts
changed needs no other step. The notes ask for a `REINDEX` of indexes it does not have: btree on `bpchar` without a
length, GIN, those of the extensions `pg_trgm`, `btree_gist` and `ltree`, and the index of a TOAST table after a
`REINDEX CONCURRENTLY`. An index made or rebuilt that way by hand needs it. They also ask for a new full backup where
incremental backups are used; `backup-db.sh` makes none. The notes count btree on `char(n)` as safe, but `amcheck` of
17.12 answers "metapage incorrectly indicates that deduplication is safe" for such an index made by an earlier release
(three of the listing photo tables: `uq_listing_photos_upload_key`, `idx_listing_photos_content_sha256`,
`idx_listing_photo_variants_sha256`). `REINDEX INDEX <name>` ends the message.

**When the pull changed the start command of `postgres`** (`docker/test-env/compose.yaml`): the `up` replaces the database
container on the same volume too, a short outage; no dump is needed for it. After it, the queries of line 9 of A1, with `F`
as above, given to `sudo docker compose $F exec -T postgres sh -c 'psql -X -At -U "$POSTGRES_USER" -d "$POSTGRES_DB" -f -'`.

**A database that goes away without a word (SV-462).** The API asks for keep-alive on its database connections, and the
`sysctls` of the `api` service say how soon a silent one is probed: a query whose database machine or network is gone ends
after about 2 minutes, and the pool opens a new connection. Any other host of the API needs the same three
`net.ipv4.tcp_keepalive_*` values, on the container when the API runs in one: a container starts with the defaults of Linux, 2
hours, whatever its machine has. This command, with `F` as in "Restore into a scratch database" below, prints 60, 10 and 6:

```bash
sudo docker compose $F exec -T api sh -c 'cd /proc/sys/net/ipv4 && cat tcp_keepalive_time tcp_keepalive_intvl tcp_keepalive_probes'
```

It does not cover a query that never reached the database: Linux repeats its packets for about 15 minutes first. Nor does it
end a query on a database whose machine still answers, be it slow or hung: that needs a `socketTimeout` (SV-462, open).

**The clock (SV-460).** The machine's time service must correct the clock slowly, not in steps, once it runs.
`systemctl is-active chrony systemd-timesyncd` shows which one does. With chrony, a `makestep` line in its configuration ends
with a small count, such as `makestep 1 3`, and `chronyc tracking` shows the offset; look up what any other service does with a
large offset. The API survives a step back: the ids of new rows go on from the last one, also after a restart, and the log says
`ID_CLOCK_BEHIND` once for a step of 100 ms or more. After a clock that was ahead, new ids stay ahead until the real time has
passed them, restarts included. Times, deadlines and token lifetimes follow the wrong clock all the same.

**An id far ahead of the clock (SV-501).** At each start the API reads the highest id of every table and goes on after the
highest of all. Two lines of the log, each with the names of the tables and never an id, say that this one is odd. A row
written by hand, an import, a seed or a clock that was ahead can leave such an id. This query, with a table of the line for
`<table>`, shows the rows and the time their ids stand for, the highest id first:

```sql
SELECT id, timestamptz '2010-11-04 01:42:54.657+00' + (id >> 22) * interval '1 millisecond' AS time_of_id
FROM "<table>" WHERE id >> 22 > (extract(epoch FROM now()) * 1000)::bigint - 1288834974657 + 86400000
ORDER BY id DESC LIMIT 20;
```

Look at the clock first: when it stands days behind, every table with new rows is named, and the clock is what to correct.
Then restart the API, and the line is gone.

- **`ID_STORED_AHEAD`**: an id more than a day ahead of the clock. The API runs, and new ids are still unique and still grow;
  only the time in them is wrong until the clock has passed it. `ID_CLOCK_BEHIND` comes with it at the first new id, also
  when the clock is right. New rows of every table go on from there, so the next start names those tables too, and the row
  that began it is the lowest one of all these tables (the query with `ORDER BY id`). Correct it only right after it came in,
  before the API has written others: stop the API, make a dump, correct the row as below, start. Later, leave it as it is,
  unless `time_of_id` lies in 2080: ids end there, so correct those rows now.
- **`ID_STORED_AT_THE_END`**: an id in the last day of what the column can hold, in July 2080; ids that go on from there
  could become negative numbers, which stand before all others. The API does not start. A running one is not stopped, since
  only a start looks: the outage comes with its next restart. The container tries again without end, so stop it. Do not go
  back to an older release to get past this: it starts, and can give those ids. The migrations of the release have already
  run.
  1. `sudo docker compose $F stop api`, with `F` as in "Restore into a scratch database" below, then a dump
     (`backup-db.sh`, below).
  2. The query above shows the row first. Find out where it came from; what happens to it is the owner's decision, like
     every change of data by hand.
  3. In one transaction, delete the row or give it a free id: one more than the highest correct id of its table, or, in a
     table that counts its ids itself, `nextval(pg_get_serial_sequence('<table>', 'id'))` (null for the other tables). The
     database does not refuse every mistake. Deleting a row of `owner_lead_activities` deletes its row of
     `owner_lead_note_idempotency_keys` too, and a new id for it is refused while that row exists: delete that one first.
     `survey_media.removed_by_save_id` and `survey_checklist_media_selections.deselected_by_save_id` hold an id of
     `survey_checklist_saves` without a foreign key: give such a save a new id, do not delete it, and change them with it.
  4. If an older release ran after the row came in, look for ids it gave after the end, in every table:
     `id < -1000000000000000000`. The API does not report them. Treat them as in step 3.
  5. Start the API. The log has neither line, or `ID_STORED_AHEAD` when other rows remain.

**Logs.** `cd /opt/sunvibe/server && sudo docker compose --env-file /opt/sunvibe/test.env -f docker/test-env/compose.yaml
logs --since 1h api` (or `caddy`, `postgres`). Each service keeps at most five files of 10 MB.

**Backup, nightly at 19:30 UTC (02:30 in Vietnam).** The VM clock is UTC (`timedatectl`). As root, in
`/etc/cron.d/sunvibe-test-backup`:

```text
30 19 * * * root /opt/sunvibe/server/scripts/ops/test-env/backup-db.sh -f /opt/sunvibe/server/docker/test-env/compose.yaml --env-file /opt/sunvibe/test.env >> /var/log/sunvibe-test-backup.log 2>&1
```

`backup-db.sh` writes `/var/backups/sunvibe-test/sunvibe-test-<UTC time>.dump` (mode 600) through a temporary name, with
its SHA-256 in `<dump>.sha256`, and exits 1 without touching the earlier dumps when the dump fails. It keeps the 7 newest
dumps (`--keep <n>`) and, with `--keep-weekly <n>`, the newest dump of each of the n most recent weeks as well; the rest
goes. A dump holds every personal datum of the database, so these two numbers also decide how long data deleted from the
application lives on in backups. `--prefix <name>` separates the dumps of two environments in one folder.

A job that stopped running reports nothing. `check-backups.sh --dir /var/backups/sunvibe-test --max-age-hours 26` exits 1
with the reason when the newest dump is missing, older than that, not a dump, not what its checksum file says, or less
than half the size of the largest dump kept: an emptied database still dumps without an error, and the last good dump is
rotated out after `--keep` nights. A database that lost its rows but not its schema can pass while there is little data.
Run it after every backup, from whatever tells a person (none is set up on this VM; SV-221). It does not replace a
restore.

**Restore into a scratch database** (a check, or before copying data back by hand), with `restore-db.sh`:

```bash
sudo /opt/sunvibe/server/scripts/ops/test-env/restore-db.sh -f /opt/sunvibe/server/docker/test-env/compose.yaml \
  --env-file /opt/sunvibe/test.env --dump /var/backups/sunvibe-test/<dump>
```

It refuses a dump that does not match its checksum file, restores it (`pg_restore --no-owner --no-privileges
--exit-on-error`) into a new database `restore_check` (`--db <name>` picks another name) of the postgres service, prints
the exact row count of every table as `<schema>.<table> <rows>` and `tables: <n>`, and drops the scratch database again.
It refuses the live database and any database that already exists, so it never overwrites data, and a failed restore drops
the half-restored scratch database and exits 1 (2 for a bad command line). The restore runs the dump's SQL as the
superuser of the server: use only dumps this environment made. `--keep` leaves the scratch database for a look by hand: a
second full copy of the personal data that no retention job cleans, so drop it the same day with the command the script
prints.

To compare with the source, take its fingerprint (rows and a checksum per table, sequences, counts of indexes and
constraints; never a value) while nothing writes to it, make the dump, and pass the file:

```bash
cd /opt/sunvibe/server && T=scripts/ops/test-env && F="-f docker/test-env/compose.yaml --env-file /opt/sunvibe/test.env"
sudo install -d -m 700 /var/backups/sunvibe-test
sudo docker compose $F stop api
sudo $T/db-fingerprint.sh $F | sudo tee /var/backups/sunvibe-test/source.txt > /dev/null
sudo $T/backup-db.sh $F
sudo docker compose $F start api
sudo $T/restore-db.sh $F --dump /var/backups/sunvibe-test/<dump> --compare /var/backups/sunvibe-test/source.txt
```

**Recover after the database is lost.** A decision of the owner: everything written after the dump is gone. The lost
database is not touched while it can still be read. Use the same env file: the ID card numbers and hashes in the dump are
read with its keys, and without them they are lost, so the env file needs its own copy outside the VM, apart from the
dumps. `$F` and `$T` are those of the comparison above.

1. An empty database, without the API (its Flyway would fill it first, and the restore then refuses it):
   - on a new VM: put the saved env file at `/opt/sunvibe/test.env` first (without it, step 4 makes new keys), then steps
     1 to 5 of the first start, the dump and its `.sha256` copied there, the image built, and
     `sudo docker compose $F up -d --wait postgres`;
   - on the same VM: `sudo $T/set-aside-db.sh $F && sudo docker compose $F up -d --wait postgres`. The script stops the
     containers, copies the lost volume to `<volume>_lost_<UTC time>`, compares the two file by file and removes the
     original only when they are the same. When the copy fails, start nothing: PostgreSQL would write to the only copy. It
     needs free disk space of the size of the volume. The copy holds personal data: remove it (`sudo docker volume rm`)
     when the owner says it is not needed any more.
2. `sudo $T/restore-db.sh $F --dump <dump> --into-empty-live`. It works only on the service's own database, while that is
   empty and nobody is connected, in one transaction: a failure leaves it empty, so it can be run again. Copy
   `<dump>.sha256` with the dump: without it the dump is not checked, and the script only says so.
3. End every session, reset link and one-time code the dump brought back. Some of them were ended after the dump, and the
   record of that is lost with the database, so a revoked token would work again. Everyone signs in again:

   ```bash
   sudo docker compose $F exec -T postgres sh -c 'psql -X -q -At -U "$POSTGRES_USER" -d "$POSTGRES_DB" -f -' \
     < $T/end-sessions.sql
   ```

4. Were the ID card keys rotated after the dump? Count the rows per key (section 15 step 1); the owner puts the key of every
   id that is not active into the retired lists first. Without it those accounts cannot sign in and their numbers count as
   free. Then start the API, of the commit that made the dump or a later one (Flyway migrates forward, never back), with the
   command of step 6 of the first start. With survey photos on, first set the reconciliation of section 4 for this one start.
5. The smoke checks of step 7, a sign-in, and the newest rows of the business: the last lead and the last registration.
6. What changed after the dump is back as it was. A password changed since then is the old one again: an account that
   changed it because it was stolen needs a reset. An account locked, a role revoked or data deleted since then: repeat
   those acts from what people and the logs still know. A confirmation request to an owner that was used, declined or
   voided since then is open again until its 7 days end: whoever sent it checks it. An outbox row may be delivered a second
   time (its consumers allow that, section 11). What a landlord on paper said about old confirmations since then is gone too,
   so an earlier yes may hold again, and an account that could stop its home cannot. No log says which leads they are: the
   query below lists every lead whose latest answer is a yes, the newest first. Its answer is handled as the monthly list of
   C4: one ADMIN gets it as a file and opens the check of each lead, a lead they had a part in goes to another checker who had
   none, then the file is deleted, and it goes into no ticket, chat or log. They ask the colleagues who checked in that time.
   Only where a no or a doubt was heard since do they store it again: a doubt needs no call, a no needs a new one. When
   nobody remembers, they store a doubt: the accounts count again until an independent checker has asked the landlord once
   more.

   ```sql
   SELECT lead_id, recorded_at FROM (
       SELECT DISTINCT ON (lead_id) lead_id, answer, recorded_at FROM inventory_old_confirmation_answers
       ORDER BY lead_id, recorded_at DESC, id DESC) latest
   WHERE answer = 'AGREED' ORDER BY recorded_at DESC;
   ```

**The first staff account (owner decision OD-3; test environment only).** After the owner signs up on
`https://test.sunvibe.vn`:

```bash
cd /opt/sunvibe/server
sudo docker compose --env-file /opt/sunvibe/test.env -f docker/test-env/compose.yaml exec -T postgres \
  psql -v ON_ERROR_STOP=1 -U sunvibe -d sunvibe_core -v email='<the sign-up email>' \
  < scripts/ops/test-env/grant-super-admin.sql
```

It grants `SUPER_ADMIN` to the one active account with that email and prints the account's roles; a second run changes
nothing. It refuses, grants nothing and exits 3 when no single active account matches. The grant writes no audit event.
The owner signs in again; then `SUPER_ADMIN` grants `ADMIN` through the API. Never run it on a production database: section
13 is the runbook there.

**Teardown.** The key `sunvibe_test_ed25519` (plan D-9) serves this VM only, so it goes with it.

1. `cd /opt/sunvibe/server && sudo docker compose --env-file /opt/sunvibe/test.env -f docker/test-env/compose.yaml down -v`
   (containers, network, the database and certificate volumes), then `cd /` and
   `sudo rm -rf /opt/sunvibe /var/backups/sunvibe-test /etc/cron.d/sunvibe-test-backup /var/log/sunvibe-test-backup.log`.
2. Remove the key's line from `~/.ssh/authorized_keys` on the VM, then terminate the instance with its boot volume in the
   Oracle console.
3. On the owner's Windows profile: delete `%USERPROFILE%\.ssh\sunvibe_test_ed25519` and `sunvibe_test_ed25519.pub`, and the
   VM's line in `known_hosts`.
4. Delete the SMTP key of the test Brevo account, the DNS records `api-test` and `test`, and the Vercel project of the test
   web.

## 11. Outbox: dead rows (ADR-014 decision 8)

A row of `outbox_events` goes `DEAD` when a consumer with the default policy failed its 10th attempt (about 16 hours), or
when its consumer is not in the running API's subscription list after it was due for 24 hours (`NO_CONSUMER`; 5 minutes in
releases before E07-S4). Until then such a row raises `OUTBOX_QUEUE_STALE` once it was due for 5 minutes. The API
logs `OUTBOX_DEAD` once per row, and `OUTBOX_DEAD_ROWS dead=<n>` in every status run (5 minutes) while one exists; the
`OUTBOX_STATUS` line counts them. Nothing retries a `DEAD` row by itself.

1. List them; the output holds ids, type, consumer, attempts and error code, never the payload:
   `psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -f scripts/ops/outbox-dead-list.sql`
2. Fix the cause: the consumer's own logs around the `OUTBOX_DELIVERY_RETRY` lines of that row (by `rowId`), or, for
   `NO_CONSUMER`, deploy the version that subscribes the consumer.
3. Requeue one row by its id, or every `DEAD` row of one consumer; each prints the ids it put back, due at once:
   `psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -v row_id=<id> -f scripts/ops/outbox-requeue-dead-row.sql`
   `psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -v consumer=<name> -f scripts/ops/outbox-requeue-dead-consumer.sql`

Consumers are idempotent and read the current state (ADR-014 decision 6), so a requeued row delivered twice does no harm.
`OUTBOX_REMOVAL_FAILED` is no dead row: a removal consumer retries every 5 minutes without limit, and the line asks for the
cause to be fixed while it retries. `listing-page` is such a consumer: it tells the web app to drop the stored pages of a
listing that changed, so while one of its rows fails, a page of a hidden listing may still be readable. Two more came with
E06-S14. `listing-photo-removal` deletes the public copies of photos that are no longer shown, so while one of its rows fails, such
a photo may still answer at its address: section 18 at once. `listing-photo-copies` records what has to be copied or removed, so
while one of its rows fails, the public copies of that listing stay as they are.

**After a rollback below E07-S4 or below E06-S14, and the release after it.** Code older than E07-S4 does not know `listing-page`
and buries its rows after 5 minutes. Code older than E06-S14 knows neither `listing-photo-copies` nor `listing-photo-removal`;
their rows go `DEAD` too, after 24 hours or, below E07-S4, after 5 minutes. Once the newer code runs again:

1. `scripts/ops/outbox-dead-list.sql`: look for `listing-page`, `listing-photo-copies` and `listing-photo-removal`. The check query
   of section D does not count these rows.
2. Requeue them, one consumer at a time (step 3 above, `-v consumer=listing-page`, then the two others). Then, after a rollback
   below E07-S4, run the all-pages script of section 17: the older code told the web app of no change it made itself.
3. List again: no row of the three is left.

**A page signal that keeps failing** (listing-detail E07-S4 spec E07S4-D16), in this order:

1. List what failed and is still tried, of every consumer; ids, type, consumer, attempts, error code and times only:
   `psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -f scripts/ops/outbox-retrying-list.sql`
2. Read the log around the lines of that row (by `rowId`). `LISTING_PAGE_REVALIDATION_FAILED status=<n>`: the web app did not
   take the signal. 401 means that it refused it: another key or key id on the two sides, or clocks more than 5 minutes
   apart. 0 means that no answer came, any other number that something else answers at that address.
   `LISTING_PAGE_STILL_SHOWN status=<n>`: it took the signal, and the page of a hidden listing still answers `<n>` and not
   404; 403 or 429 can be a web host that refuses the API's request. Neither line: the listing could not be read.
3. Fix that cause. The next try, at most 5 minutes later, ends the row by itself.
4. Only when the row itself is wrong (written by hand, or by a release whose event has another shape) no try can succeed.
   Run the all-pages script and check it (section 17); then nothing depends on the wrong row any more, and it can go:
   `psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -v row_id=<id> -f scripts/ops/listing-page-end-row.sql`
   It takes a row of `listing-page` that failed and is still tried, and refuses every other id. When the API holds the row at
   that moment, it logs one `OUTBOX_LEASE_LOST`.

## 12. The API image (SV-218)

`docker/api/Dockerfile` builds the image on the machine that runs it. There is no registry yet: that choice goes with the
hosting. From a clean checkout of the commit to deploy:

```bash
scripts/ops/build-api-image.sh                     # sunvibe-api:<first 12 digits of the commit>
scripts/ops/check-api-image.sh <image> [<commit>]  # the same check on any image, for example before a deploy
```

The build takes the files of the commit (`git archive`), not those of the folder, and refuses a checkout with an
uncommitted or untracked file; `build-api-image.sh <name>` gives the image that name too, once it passed the check. The
check fails (exit 1) unless the image names the full commit in its label `org.opencontainers.image.revision`, runs as a
user that is not root, has no value under a name like a secret and no URL with a password in its environment, labels or
build history, and holds only `app.jar`, which its process cannot change. Neither script reads an env file: every secret
reaches the container when it starts. Neither looks into the jar, or for known vulnerabilities in the packages of the
image. Rebuild when a base image is updated (both are pinned by digest), not only when the code changes.

Which commit runs: `docker image inspect -f '{{index .Config.Labels "org.opencontainers.image.revision"}}' <image>`, on the
image. `docker inspect` on the container prints its secrets.

### The health check (SV-098)

`GET /actuator/health` needs no token and answers `{"status":"UP"}` with 200, or `{"status":"DOWN"}` with 503. It asks one
thing, whether the API gets a working database connection. Mail, the photo store, ClamAV and the photo processor are left
out on purpose: without them the API still serves everything else.

- Use GET: a HEAD is answered 401. Give the check a timeout of its own, about 5 seconds, and count no answer as a
  failure. The API promises no time for its 503: it borrows a connection twice, one after the other, each may wait the
  pool's 30 seconds, and a database that hangs instead of refusing was not tested.
- Act on several failures in a row (three, 10 to 30 seconds apart), never on one: a short moment with every connection
  taken fails a check while the API still serves.
- Each failed check writes a stack trace to the log (171 lines when measured), so a frequent check, or anybody who
  calls the path often during an outage, pushes older lines out of a small log.
- **What a failure does: it calls somebody.** With one instance, taking it out of traffic closes the whole API; that is
  for a host with a second one. **It must not restart the API by itself:** a restart does not bring a database back, the
  API does not start without one, and a restart empties the rate limits, which are kept in memory. A host that can only
  restart on a failed check needs the liveness answer first, which is not open today:
  `management.endpoint.health.probes.enabled: true`, a rule for `/actuator/health/liveness` in `SecurityConfig`, and the
  tests of `HealthEndpointApiTest` changed with them.
- At a start it answers nothing until the migrations are done; give the host's check that long before it counts.

### The media images and Debian's security fixes (SV-220)

`docker/media-processor` and `docker/media-fixtures` install from `snapshot.debian.org` as it was on `DEBIAN_SNAPSHOT`, so
their packages change only when that date does. The workflow `Debian pins` compares them with Debian's live security
and stable archives every Monday and fails with the names of the packages that are behind. It can be started by hand
(Actions, Debian pins, Run workflow), or run as `bash scripts/ci/check-debian-pins.sh` on a machine with Docker.

**Nothing else says that a fix is out.** GitHub mails a failed scheduled run only to the person who last changed its
schedule, and it switches scheduled workflows off in a public repository after 60 days without activity. So before each
deploy, and once a month, look at the last run: green, and less than 8 days old. Who gets the alert is open (SV-221).
When it is red:

1. Set `DEBIAN_SNAPSHOT` in both Dockerfiles to a time after the fix came out, the same in both.
2. A package marked `(pinned)` also gets its new version in the Dockerfile. A build that cannot find a pinned version
   names it.
3. Run the check again until it passes, and open a pull request: its build runs the processor's tests on the new image.
4. After the merge, build the processor image on each host that runs it and set the new `processor.version` there.

The check knows neither a hole that Debian has not fixed yet, nor the API and ClamAV images, nor what a host runs: a host
with an older image is behind while the job is green. The scan of ADR-011 before the go-live of the photos stays due.
"cannot tell" (exit 2) is no verdict: Debian or the snapshot service did not answer, or a build failed. Run it again.

## 13. The first administrator of an environment (SV-142; auth-email-access hardening spec HO-7)

On an empty database nobody can enter the staff area: the API grants no `SUPER_ADMIN`, and only a `SUPER_ADMIN` grants
`ADMIN`. **Who:** the operator with access to the database runs it; the holder of the account is the owner (hardening note,
decision 7). **When:** once per environment, in the step the production order gives it (HO-9). No password is typed, set or
read by the operator.

1. The holder signs up on the web like anyone else and proves the email with the code sent to it. While public sign-up is
   closed, this is the short window HO-9 describes. A strong password of its own: this account can grant every staff role.
2. The operator looks the account up. The script shows its id, the time it was made and its roles, and changes nothing.
   From the folder of the checkout, with the compose file and env file of the environment; `read` takes the address, so it
   stands in no command line, shell history or `sudo` log. First the address alone, then the rest:

   ```bash
   read -r -p 'address: ' ADDRESS
   ```

   ```bash
   Q="'"; [[ "$ADDRESS" != *\\* ]] || unset ADDRESS   # a backslash is a command to psql
   grant() { { printf "\\set email '%s'\n" "${ADDRESS//$Q/$Q$Q}"; cat scripts/ops/grant-first-super-admin.sql; } \
     | sudo docker compose -f <compose-file> --env-file <env-file> exec -T postgres \
       sh -c 'psql -X -U "$POSTGRES_USER" -d "$POSTGRES_DB" "$@"' psql "$@" -f -; }
   grant
   ```

   On a managed database the last part of the pipe is `psql service=<name> -X "$@" -f -`, with the connection in
   `~/.pg_service.conf` and the password in `~/.pgpass` (mode 600), never in a URL on the command line. Check with the
   holder, by voice, that the time is when they signed up.
3. `grant -v confirm='<user id>'`. It grants `SUPER_ADMIN` and writes the audit event `ROLE_GRANTED`
   (`by=grant-first-super-admin.sql`) in one transaction. Then `unset ADDRESS`.
4. It refuses and exits 3, granting nothing, when a live account already holds `SUPER_ADMIN`, when no single active account
   has proven that email, or when the id is another account's. A refusal because of an existing `SUPER_ADMIN` nobody
   expected is an incident: stop and tell the owner.
5. The holder signs out and in again, so that the token carries the new role, and opens the staff area. Then they grant
   `ADMIN` to the people who need it through the staff API, and use the `SUPER_ADMIN` account for that alone.
6. Verify, read only: `SELECT u.id, u.created_date FROM users u JOIN user_roles ur ON ur.user_id = u.id JOIN roles r ON
   r.id = ur.role_id WHERE r.name = 'SUPER_ADMIN' AND u.deleted_at IS NULL;` answers that one id. Record the date, the
   environment, the operator and the user id; never the email.

The account is the only one of its kind: when its holder loses the password, the recovery by email is the way back, so its
mailbox needs two-factor sign-in. When mailbox and password are both lost, the script refuses because the old account still
holds the role: that is the owner's decision, not a step of this runbook.

## 14. Rehearse the loss of the database (SV-219)

```bash
scripts/ops/test-env/rehearse-restore.sh --image <api image> [--audit-rows <n>]
```

It runs on any machine with Docker, on containers of its own and with made-up data: migrate, seed, fingerprint, back up,
restore into a scratch database, remove the database with its volume, recover into a new one, compare, end the sessions,
start the API, sign in, grant the first administrator (section 13). It also proves that the live database, a name in use
and a dump cut short are refused, each for its own reason, and that setting a lost database aside twice keeps the first
copy. One line per step with its seconds; everything it made is removed at the end. Run it after a change of
these scripts, of the PostgreSQL version or of the image. It proves the procedure and the files, not the backups of an
environment: for those, restore a real dump on the real host (section 10) at the interval the owner sets, and record it.

## 15. Rotate the keys of the ID card numbers (SV-223)

A stored ID card number names the key it was written with: `users.id_card_number` is `v1.<key id>.<base64>` (AES-256-GCM)
and `users.id_card_number_hash`, which finds a number in use, is `v1.<key id>.<hash>` (HMAC-SHA256). The key id is the start
of a SHA-256 of the key: it needs no setting, and nobody gets the key back from it. A value without a name comes from
before SV-223; the API reads it with every key it has. The two **active** keys write. The **retired** keys only read:

| Env key | Holds |
|---|---|
| `ID_CARD_CRYPTO_KEY`, `ID_CARD_CRYPTO_INDEX_KEY` | the active encryption key and the active index key, base64 of 32 bytes each |
| `ID_CARD_CRYPTO_RETIRED_KEYS`, `ID_CARD_CRYPTO_RETIRED_INDEX_KEYS` | earlier keys, separated by commas; no line outside a rotation |
| `ID_CARD_CRYPTO_ROTATION_ENABLED` | `true` lets the API rewrite the stored rows; no line outside a rotation |
| `ID_CARD_CRYPTO_ROTATION_INTERVAL` | the pause between two batches of 500 rows; `1m` without a line |

The API refuses to start when a key is no key or stands in two places. When it starts it logs the ids, never a key:
`ID_CARD_KEYS encryption active=<id> retired=[<ids>] index active=<id> retired=[<ids>]`.

**When:** after a leak or a suspicion of one, when somebody who knew the keys leaves, and at the interval the owner sets.
**Who:** the owner approves every run on real numbers; note the date. Whoever may open the env file changes it (in the test
environment only the owner, section 10). Rotate both keys together unless only one is lost.

**Recreate, not restart.** `docker compose restart`, and `stop` then `start`, keep the old environment: the keys would not
change. Below, "start the API again" is `up -d --no-build --force-recreate api` with the usual files (`$F` of section 10),
then a look at the new `ID_CARD_KEYS` line.

1. Take a backup. Count the rows per key: `psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -f scripts/ops/id-card-key-usage.sql`, or
   where the database publishes no port
   `sudo docker compose $F exec -T postgres sh -c 'psql -X -q -At -U "$POSTGRES_USER" -d "$POSTGRES_DB" -f -' < scripts/ops/id-card-key-usage.sql`.
   It prints `purpose|key id|live rows|deleted rows`, no value. Every id must be in the `ID_CARD_KEYS` line, or that key is
   missing. Two entries are no ids and never stand in that line: `untagged`, a value from before SV-223, whose key shows only
   in step 4 (`unreadable` when it is missing), and `other`, a form the API never wrote: look at what did. The rows of
   `encryption` and of `index` add up to the same number. Note these ids with the backup: it needs their keys.
2. Make two new keys, each with `openssl rand -base64 32`, straight into the secret store. In the env file, with an editor
   and never on a command line: move the two active keys to the front of the retired lists, put the new ones in their
   place, set `ID_CARD_CRYPTO_ROTATION_ENABLED=true`. **Renew the copy of the env file outside the host now**: once the new
   keys write, a backup cannot be read without them.
3. **Stop every instance of the API, then start it again,** not one after the other: while two instances have different
   active index keys, the unique index does not see that both store the same number. Let no users in before the
   `ID_CARD_KEYS` line shows the new ids as active and every id of step 1 as retired. A missing index key makes no error: a
   number in use would simply be accepted again.
4. Wait for `ID_CARD_KEY_ROTATION rewritten=.. skipped=.. duplicates=0 unreadable=0 remaining=0 passEnded=true`. People
   work on meanwhile. A row held by a sign-in is skipped and taken in the next pass.
5. Count again as in step 1: only the two new ids, and the same totals plus the new sign-ups. Then **remove** the lines of
   the two retired lists and of the switch (an empty value fails `gen-secrets.sh --check`), start the API again and renew the
   copy of the env file. Keep the old keys in the secret store, marked retired with the date, for as long as a backup that
   needs them is kept; then delete them there. After a restore of such a backup, put them in the retired lists before the API
   starts and rotate again.

**Stop:** set the switch to `false` and start the API again, or just stop the API: each row changes in one statement, both
columns together, so a stop at any moment leaves no half-written row. Keep the retired keys configured. **Repeat:** switch it
on again; it takes only the rows that are not under the active keys. **Go back:** swap the active and the retired keys and
follow steps 3 to 5; never back to a key that leaked. An API version from before SV-223 cannot read the new form, and every
saved account gets that form even without a rotation: before the first deploy of SV-223, step 1 must print nothing, or there
is no way back to an older image.

**Rows that stay** (`remaining` does not reach 0). `ID_CARD_KEY_ROTATION_LEFT` names up to 20 accounts by user id:

- `reason=duplicate` with `users=[<a>=<b>]`: both live accounts hold the same number, `<b>` under the active index key. It
  comes from step 3 not followed, or from a sign-up while an index key was missing. **Urgent:** `<a>` still signs in, but a
  change or reset of its password, a new e-mail and a phone confirmation fail with 500 until it is settled, and its old keys
  must stay configured. Which account keeps the number is the owner's decision; the other one is emptied as below.
- `reason=unreadable`: the key of the row is not configured, or the value was changed. Find the key by its id, see below.

An `index` count that stays while `remaining=0` is a hash without a number. The API never writes one; look at what did.

**A leaked key.** The encryption key with a copy of the database or a backup gives every number. The index key is as serious:
there are few enough ID card numbers to try them all. A rotation protects the live rows from then on, not the copies that
are already out, nor what still holds the old values: older backups, `_lost_` volumes (section 10), the freed space in
the table's own files until `VACUUM FULL users` in a quiet hour, and the log a PostgreSQL wrote without the
settings of line 9 of A1. Such a log gets a hash whenever the unique index refuses one: when somebody signs up with a
number at the moment the rotation moves it, and at every failed save of a `duplicate` account. Delete what the owner
does not need. Whether people must be told is the owner's decision.

**A lost key.**

- The index key alone: no number is lost, but a number in use is not recognised until its hash is built again.
  1. Where `AUTH_PHONE_MODE` is `on`, close the sign-up by phone, the only way a number comes in. Prefer `legacy-login`, with
     `AUTH_PHONE_LEGACY_LOGIN_UNTIL` a few days ahead: accounts without a verified e-mail still sign in with phone and
     password, the others by e-mail. `off` stops the sign-in by phone too, and so locks out accounts that hold a number. Both
     also stop the phone confirmation and the password reset by SMS.
  2. Put a new active index key in, leave the lost one out of the list, and rotate, with
     `ID_CARD_CRYPTO_ROTATION_INTERVAL=1s` for a short time. The hashes are built again from the numbers.
  3. Open the sign-up at `remaining=0`. When whole passes end with `rewritten=0 skipped=0` and rows remain, only the rows
     named above are left. With `duplicate` rows alone it may open: `<b>` makes the number recognised, and the pair still has
     to be settled. With `unreadable` rows it stays closed, because their numbers are not recognised: put their encryption
     key back, or the owner has those accounts emptied.
  4. To open it, set `AUTH_PHONE_MODE` back in the env file and start the API again; the changed line alone does nothing.
- The encryption key: the numbers under it are gone, in every backup too. No script brings them back, and the accounts that
  hold one cannot sign in (500), because the API reads the whole account. First look in the secret store, the env files of
  the hosts and their backups, and put the key in the retired list: everything works again. Only when it is lost for good,
  and on the owner's decision, empty those accounts. The app has no form yet in which they could give the number again.
- So the active and the retired keys are kept in the secret store and in one more place than the host that runs the API.

**Empty an account** (the owner's decision, with a backup): in one transaction, commit only when the row count is the one
expected. By user id for a duplicate, and for the accounts of `reason=unreadable` whose value is `untagged`:
`BEGIN; UPDATE users SET id_card_number = NULL, id_card_number_hash = NULL WHERE id = '<user id>';`. For every row of a lost
key the condition is `starts_with(id_card_number, 'v1.<key id>.')`, and the count is the one of the script for that id.

**Rehearse** it on any machine with Docker, on containers of its own and with made-up data, after a change of this code or of
the image: `scripts/ops/test-env/rehearse-key-rotation.sh --image <api image>`. It goes through steps 2 to 5, takes the key
away and puts it back, checks sign-in and the refusal of a number in use after every step, and finds no key, number, stored
value or hash in the logs of the API and of PostgreSQL. One line per step; everything it made is removed at the end.

## 16. A 503 of a command that is no fault (SV-461, SV-472)

A command of a survey, of an owner lead, of a territory, of a listing, of a brokerage agreement or of the inventory intake
(the owner's confirmations included), the public owner form, or the direct create of a property, that waits longer than
`app.command.lock-wait` for one lock, or takes longer than `app.command.bound` in all, stores nothing and answers 503 with
`Retry-After: 2`: `CHANGE_IN_PROGRESS`, or `MEDIA_SERVER_BUSY` for a survey photo upload. A checklist
save answers 429 instead. The log has a WARN line for each, without a stack trace,
beside the lines `org.hibernate.orm.jdbc.error` writes about the statement:
`A <command> was refused: a row it needs was held for too long (correlationId=...)`, or `... it did not end in time ...`.
`A photo claim release was refused` after a photo upload means that the photo takes its file again only after the next sweep
that finds it older than 15 minutes, and that its received file may stay in the store until a sweep.
`A listing photo claim release was refused` after the upload of a listing photo means
that the photo takes its file again 15 minutes after that upload began. `A landlord log row was refused` follows a refusal
that went out as usual; only its row in `inventory_access_logs` is missing. `A password check was refused` belongs to a
confirmation or withdrawal of an owner, which checks the password before the command begins: each of the two has these
limits for itself. The answer does not say whether the password was right, and no wrong one is counted.
An urgent take-down of a listing waits for the whole of `app.command.bound` and is refused only when others hold that
listing for longer: send it again, and when it keeps coming back look for the transaction as below.
A single line means that two people changed the same record at once. Many lines, or lines for many minutes, mean that a
transaction stays open: look for the oldest one in `pg_stat_activity` (`xact_start`, `state`, `wait_event_type`).

A person has at most `app.survey.command.in-progress` of the survey commands in progress at the same time (SV-473); the next
one answers 429 `RATE_LIMITED` with `Retry-After: 2` and does not begin. The number belongs to the size of the connection pool:
together with `app.survey.checklist.saves-in-progress` it stays at half of it. Photo records
and the starts of photo uploads have a limit of their own, `app.survey.media.starts-in-progress`, and answer 503
`MEDIA_SERVER_BUSY`. With the 3 upload bodies of a person all of these come to 16 of the 20 connections. Each of these three
settings is 1 to 10; with another number the application does not start and names the setting. It checks each number alone,
not their sum and not the size of the pool: keep the sum as above when one of them changes.
`A survey command was refused: its user has 6 in progress, the most allowed (correlationId=...)` in the log is such a limit;
the same for `A photo upload start` and `A checklist save`, and for the saves of a minute
`A checklist save was refused: its user has none left of 60 a minute (correlationId=...)`. It does not name the person. A few
lines are a page that sends much at once; lines for many minutes mean that one or more clients do not stop. A refused
upload body leaves no line; every refusal by one of the three settings, or by the saves of a minute,
writes a line to the log.

## 17. Stored listing pages: the emergency refresh

The web app stores the page of a listing for up to 60 minutes. When a listing changes, the API tells it to drop that page
(the page signal, listing-detail E07-S4): an outbox row of the consumer `listing-page`, delivered within seconds, tried every 5
minutes until it succeeds (section 11).

**When to run it.** At once after an urgent unpublish of a listing whose page must not be read for another minute, without
waiting for an alert or for the 60 minutes. For all pages: after the page signal was turned on or a rollback went forward
again (section 11), after the public read went off, or on again with the same web build (section D).

**One listing.** Its page and the sitemap are dropped, and the API asks for the page of a hidden listing and expects 404. The
code is read in lower case too:

`psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -v code=<TD-XXXX-XXXX> -f scripts/ops/listing-page-refresh-one.sql`

**All of them.** Every listing page and the sitemap; no page is asked for:

`psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -f scripts/ops/listing-page-refresh-all.sql`

Each prints the id of the row it wrote, a negative number.

**Check.** One listing: open its address in the web app, or `curl -s -o /dev/null -w '%{http_code}\n' "<its address>"`, which
answers 404 for a hidden one. All: the row is `DONE`, a few seconds later:

`psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -c "SELECT status, attempts, last_error_code FROM outbox_events WHERE id = <row id>;"`

`DONE` proves nothing while the page signal is off: the row is then done without a call. The API's log says
`LISTING_PAGE_SIGNAL_OFF` at its start when that is so and the public read is on.

**When it does not work,** or the web app or the key is the problem: build and deploy the web app again. It starts without a
stored page. Then find the cause (section 11, "A page signal that keeps failing").

**The settings.** Three variables of the API, all set or all empty; empty turns the signal off:

| Variable | Value |
|---|---|
| `LISTING_PAGE_SIGNAL_WEB_URL` | the web app's address as the API reaches it: `https://`, the host and at most a port, without a `/` at the end; `http` only to this machine or to a container by a name without a dot |
| `LISTING_PAGE_SIGNAL_KEY_ID` | the name of the key pair, 1 to 40 of `a-z`, `0-9` and `-`; a new pair gets a new one |
| `LISTING_PAGE_SIGNAL_PRIVATE_KEY` | the private half. **Secret**: in the secret store of the API only, never in the web app, a ticket or a chat |

**Make a key pair** (*not run*: written from the documents of openssl), on the machine that fills the secret store, in an empty
folder. Only the public half is printed:

```bash
umask 077
openssl genpkey -algorithm ed25519 -out page-signal.pem
openssl pkcs8 -topk8 -nocrypt -in page-signal.pem -outform DER -out page-signal.der
openssl base64 -A -in page-signal.der -out page-signal.txt   # the value of LISTING_PAGE_SIGNAL_PRIVATE_KEY, not printed
openssl pkey -in page-signal.pem -pubout -outform DER | openssl base64 -A; echo   # the public half, for the web app
```

Put the content of `page-signal.txt` into the secret store without showing it, then delete the three files (`shred -u`).
Each environment has a pair of its own.

**Turn it on,** once the releases of the API and of the web app that hold E07-S4 both run, in this order. The other way round
every signal fails and alerts until the web app knows the key:

1. The web app gets the public half: `LISTING_PAGE_SIGNAL_KEY_ID` and `LISTING_PAGE_SIGNAL_PUBLIC_KEY`.
2. The API gets the three variables; restart it.
3. The all-pages script: changes made while the signal was off told the web app nothing.

**Change the key,** as a routine or because it may be known to somebody else:

1. Make a new pair with a new name. The web app gets it as `LISTING_PAGE_SIGNAL_KEY_ID_NEXT` and
   `LISTING_PAGE_SIGNAL_PUBLIC_KEY_NEXT`, beside the old pair; both are accepted.
2. The API gets the new name and the new private half; restart it. Check it with the all-pages script.
3. In the web app, move the new pair to `LISTING_PAGE_SIGNAL_KEY_ID` and `LISTING_PAGE_SIGNAL_PUBLIC_KEY` and empty the two
   `_NEXT` variables. Only now the old key is refused; when it may be known to somebody else, do this step at once. With it
   somebody can make the web app build pages again, and nothing more.

## 18. Public copies of listing photos: emergencies

A photo that left the website has to stop answering at its public address, within 10 minutes and in an incident within 60. The
API does this by itself (section E2); this section is for when it does not, or when nobody may wait. Purging alone does not help
while the object is still in the bucket: the image host stores it again with the next request. So **the object goes first, the
purge comes after it, and the check comes last.** The steps at the image host are done in its dashboard, with an operator's own
account, never with a token of the API (*not run*: read from its documents).

The addresses of a listing are the base URL of the image host (`LISTING_PUBLIC_MEDIA_BASE_URL`), a `/` and each line of:

`psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -v code=<TD-XXXX-XXXX> -f scripts/ops/listing-image-addresses.sql`

It names every copy that is not gone, two lines for each. No line means that every address of the listing answered 404. An address
shows a photo to whoever has it, so it goes into no ticket and no chat.

**An urgent unpublish whose photos may not be seen for another minute:**

1. Before: run the script above and keep its lines, because a copy that is gone is not named any more.
2. Take the listing down in the workspace (urgent unpublish), then its stored page (section 17).
3. Run the script again after a few seconds, until it prints nothing. When it still names a copy after a minute, delete these keys
   in the bucket with an operator's credential.
4. Purge the addresses of step 1 at the image host.
5. Check each one: `curl -s -o /dev/null -w '%{http_code}\n' "<address>"` answers 404.

**A purge fails, or an address still answers** (`LISTING_PHOTO_COPY_REMOVAL_FAILED` with `PURGE_FAILED` or `STILL_PUBLIC`,
`LISTING_PUBLIC_PHOTO_SWEEP_STILL_PUBLIC`):

1. "Purge everything" at the image host, within 60 minutes of the line. All images are then read from the bucket once more, and
   nothing is lost by it.
2. Look for the cause: the WARN lines `LISTING_IMAGE_PURGE_FAILED status=<n>` before it. 401 or 403 is the purge token: expired,
   for another domain, or the network address of the API changed. 0 means that no answer came. Mend it, and restart when a
   setting changed.
3. Check: `copies_removing` of `q listing-photo-copies-status.sql` falls to 0 within a few minutes. The objects behind
   `LISTING_PUBLIC_PHOTO_SWEEP_STILL_PUBLIC` are in no list any more, and no later run asks for them: for that line step 1 is what
   takes the images away, whatever the cause.

**A delete fails, or the publish token expired** (`LISTING_PHOTO_COPY_REMOVAL_FAILED` with another code,
`LISTING_PUBLIC_PHOTO_SWEEP_FAILED`):

1. A new publish token when the old one expired or is refused (section E2, "Replace a token"), and restart. The removals go on by
   themselves; when `copies_removing` falls to 0 within the 10 minutes, this is all.
2. Otherwise stop the images: delete the keys with an operator's credential, or, for many of them or without such a credential,
   switch the image domain off at the bucket. Then no image of any listing answers.
3. After that "purge everything" at the image host. Switching the domain off alone leaves what the image host has stored.
4. Check: the addresses answer 404; with the domain off, anything but 200.
5. Switch the domain on again once the objects are gone: the keys are no longer in the bucket, or the delete works again and a
   sweep ended with `LISTING_PUBLIC_PHOTO_SWEEP deleted=0`. While the domain is off the API gets no 404, so its removals may go on
   failing with `STILL_PUBLIC`. Within a few minutes after it is on, `copies_removing` is 0.

**Publication was turned off with more than 600 listings that show photos.** One instance removes the copies of about one listing a
second, so more than 600 need longer than 10 minutes. When the photos may not be seen that long, switch the image domain off and
do steps 3 to 5 of the entry before this one; the API goes on deleting meanwhile. At the end `copies_not_gone` is 0.

**No sweep finished** (`LISTING_PUBLIC_PHOTO_SWEEP_OVERDUE`: none for 2 hours; the line comes back every hour):

1. Look for `LISTING_PUBLIC_PHOTO_SWEEP_FAILED code=` before it. With `PUBLIC_STORE_UNAVAILABLE` it is the entry on a delete above;
   with `UNEXPECTED` the WARN line before it names the class of the error.
2. No such line: the sweep hangs. Restart the instance; the first sweep comes 2 minutes after the start.
3. Check: a line `LISTING_PUBLIC_PHOTO_SWEEP deleted=` follows. Until then nobody removes what has no record; the removals of photos
   that leave a listing do not depend on the sweep.

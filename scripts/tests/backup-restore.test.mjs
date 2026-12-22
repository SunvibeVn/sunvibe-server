// Behavior of the backup and restore scripts beyond what test-env-scripts.test.mjs holds (SV-219):
// - backup-db.sh writes a checksum file beside each dump and applies --keep, --keep-weekly and --prefix;
// - check-backups.sh fails when the newest dump is missing, too old or damaged;
// - restore-db.sh refuses a dump that does not match its checksum file, compares the restored database with a
//   fingerprint (--compare), and restores into the service's own database only when that is empty (--into-empty-live);
// - db-fingerprint.sh runs db-fingerprint.sql in the postgres service.
// A stub `docker` first on PATH stands in for Docker; rehearse-restore.sh runs the same scripts on real containers.
import { test } from "node:test";
import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { spawnSync } from "node:child_process";
import { existsSync, mkdtempSync, readFileSync, readdirSync, rmSync, utimesSync } from "node:fs";
import { tmpdir } from "node:os";
import { delimiter, join } from "node:path";
import { findBash, REPO_DIR, writeFile } from "./helpers.mjs";

const script = (name) => join(REPO_DIR, "scripts", "ops", "test-env", name);
const COMPOSE = ["-f", "/srv/compose.yaml", "--env-file", "/srv/test.env"];
const FINGERPRINT = "table public.roles 3 111\ntable public.users 7 222\n";
const sha256 = (text) => createHash("sha256").update(text).digest("hex");

function run(name, args, env = {}) {
  const result = spawnSync(findBash(), [script(name), ...args], {
    input: "",
    encoding: "utf8",
    env: { ...process.env, ...env },
  });
  if (result.error) throw result.error;
  return { status: result.status, stdout: result.stdout, stderr: result.stderr, output: result.stdout + result.stderr };
}

/** A stub `docker` that logs each call and answers by what the call runs in the container. */
function withStub(fn) {
  const dir = mkdtempSync(join(tmpdir(), "sv-backup-restore-"));
  try {
    const bin = join(dir, "bin");
    const log = join(dir, "calls.log").replace(/\\/g, "/");
    const stdin = join(dir, "stdin").replace(/\\/g, "/");
    writeFile(
      bin,
      "docker",
      [
        "#!/usr/bin/env bash",
        `[ "$1" != compose ] || printf '%s|%s\\n' "\${COMPOSE_PROJECT_NAME:-}" "$*" >> '${log}.projects'`,
        'case "$*" in "image inspect"*) echo sha256:1; exit 0 ;; "volume ls"*) printf "%s" "${STUB_VOLUMES:-}"; exit 0 ;; esac',
        `{ printf '%s\\n' "$@"; printf '%s\\n' '--end--'; } >> '${log}'`,
        'if [ -n "${STUB_UNREACHABLE:-}" ]; then echo "service \\"postgres\\" is not running" >&2; exit 1; fi',
        'case "$*" in',
        '  *pg_dump*) printf "PGDMP fake dump" ;;',
        '  compose*config*--images*) echo postgres:17 ;;',
        '  compose*config*) printf "name: sunvibe-test\\nservices:\\n  name: other\\n" ;;',
        '  run*) [ -z "${STUB_COPY_FAIL:-}" ] || exit 1 ;;',
        '  *live-state*) printf "%s\\n" "${STUB_LIVE_STATE:-empty}" ;;',
        '  *pg_database*) echo free ;;',
        '  *createdb*) [ -z "${STUB_CREATEDB_FAIL:-}" ] || exit 1 ;;',
        `  *pg_restore*) cat > '${stdin}'`,
        '    if [ -n "${STUB_RESTORE_FAIL:-}" ]; then',
        '      echo "pg_restore: error: could not execute query: ERROR:  duplicate key" >&2',
        '      echo "pg_restore: error: COPY failed: ERROR:  invalid input syntax for type bigint: \\"0912345678\\"" >&2',
        '      echo "DETAIL:  Key (email)=(someone@example.com) already exists." >&2; exit 1; fi ;;',
        '  *query_to_xml*) printf "public.roles 3\\npublic.users 7\\n" ;;',
        `  *fingerprint*) cat > '${stdin}'; printf "%s" "$STUB_FINGERPRINT" ;;`,
        "esac",
        "",
      ].join("\n"),
    );
    spawnSync("chmod", ["+x", join(bin, "docker")]);
    const env = { PATH: `${bin}${delimiter}${process.env.PATH}`, STUB_FINGERPRINT: FINGERPRINT };
    const calls = () =>
      existsSync(log)
        ? readFileSync(log, "utf8")
            .split("--end--\n")
            .filter((call) => call.trim() !== "")
        : [];
    const kinds = () =>
      calls().map((call) =>
        ["live-state", "pg_database", "createdb", "pg_restore", "query_to_xml", "fingerprint", "dropdb"].find((word) =>
          call.includes(word),
        ),
      );
    const backups = join(dir, "backups");
    const projects = () => readFileSync(`${log}.projects`, "utf8").trim().split(/\r?\n/);
    return fn({ dir, projects, env, calls, kinds, backups, stdin: () => readFileSync(stdin, "utf8") });
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

const dumpsIn = (dir) =>
  readdirSync(dir)
    .filter((name) => name.endsWith(".dump"))
    .sort();

test("backupDb_dump_hasChecksumFileSha256sumReads", () => {
  withStub(({ backups, env }) => {
    const result = run("backup-db.sh", [...COMPOSE, "--dir", backups], env);
    assert.equal(result.status, 0, result.output);
    const [dump] = dumpsIn(backups);
    assert.equal(readFileSync(join(backups, `${dump}.sha256`), "utf8"), `${sha256("PGDMP fake dump")}  ${dump}\n`);
  });
});

test("backupDb_rotation_removesChecksumWithItsDump", () => {
  withStub(({ backups, env }) => {
    for (const day of ["01", "02"]) {
      writeFile(backups, `sunvibe-test-202611${day}T193000Z.dump`, "old");
      writeFile(backups, `sunvibe-test-202611${day}T193000Z.dump.sha256`, "old");
    }
    const result = run("backup-db.sh", [...COMPOSE, "--dir", backups, "--keep", "2"], env);
    assert.equal(result.status, 0, result.output);
    const dumps = dumpsIn(backups);
    assert.equal(dumps.length, 2);
    assert.equal(dumps[0], "sunvibe-test-20261102T193000Z.dump");
    assert.deepEqual(readdirSync(backups).sort(), dumps.flatMap((name) => [name, `${name}.sha256`]).sort());
  });
});

test("backupDb_keepWeekly_keepsNewestDumpOfEachWeek", () => {
  withStub(({ backups, env }) => {
    // Monday 2026-10-05 to Sunday 2026-10-25: three whole weeks, all older than the dump of this run
    for (let day = 5; day <= 25; day += 1) {
      writeFile(backups, `prod-202610${String(day).padStart(2, "0")}T193000Z.dump`, "old");
    }
    writeFile(backups, "other-20261001T193000Z.dump", "another prefix");
    const args = [...COMPOSE, "--dir", backups, "--prefix", "prod", "--keep", "2", "--keep-weekly", "3"];
    const result = run("backup-db.sh", args, env);
    assert.equal(result.status, 0, result.output);
    const kept = dumpsIn(backups).filter((name) => name.startsWith("prod-"));
    // The 2 newest are this run's and Sunday 25; the 3 newest weeks are this run's, the 25th's and the 18th's
    assert.deepEqual(kept.slice(0, 2), ["prod-20261018T193000Z.dump", "prod-20261025T193000Z.dump"]);
    assert.equal(kept.length, 3);
    assert.ok(existsSync(join(backups, "other-20261001T193000Z.dump")), "another prefix is not this run's to remove");
  });
});

test("backupDb_badRetention_exitTwoBeforeDocker", () => {
  withStub(({ backups, env, calls }) => {
    for (const extra of [["--keep", "0"], ["--keep", "x"], ["--keep"], ["--keep-weekly", "-1"], ["--prefix", "../x"], ["--prefix", ""]]) {
      const result = run("backup-db.sh", [...COMPOSE, "--dir", backups, ...extra], env);
      assert.equal(result.status, 2, `${extra.join(" ")}: ${result.output}`);
    }
    assert.deepEqual(calls(), []);
  });
});

/** The dump-name time of <hours> ago. */
const stamp = (hours) =>
  new Date(Date.now() - hours * 3600_000).toISOString().replace(/[-:]/g, "").replace(/\.\d+Z$/, "Z");

function seedDump(dir, hours, { content = "PGDMP fake dump", sum = sha256(content) } = {}) {
  const name = `sunvibe-test-${stamp(hours)}.dump`;
  writeFile(dir, name, content);
  if (sum !== null) writeFile(dir, `${name}.sha256`, `${sum}  ${name}\n`);
  return name;
}

test("checkBackups_freshWholeDump_passes", () => {
  withStub(({ backups, env }) => {
    seedDump(backups, 50);
    const newest = seedDump(backups, 3);
    const result = run("check-backups.sh", ["--dir", backups, "--max-age-hours", "26"], env);
    assert.equal(result.status, 0, result.output);
    assert.match(result.stdout, new RegExp(newest));
  });
});

test("checkBackups_missingOldOrDamagedDump_fails", () => {
  const cases = [
    ["no dump", () => {}, /no dump/],
    ["too old", (dir) => seedDump(dir, 27), /hours old/],
    ["changed after it was written", (dir) => seedDump(dir, 1, { sum: sha256("other") }), /checksum/],
    ["no checksum file", (dir) => seedDump(dir, 1, { sum: null }), /checksum/],
    ["not a dump", (dir) => seedDump(dir, 1, { content: "text" }), /not a pg_dump/],
    ["dated in the future", (dir) => seedDump(dir, -5), /future/],
    [
      "far smaller than the one before",
      (dir) => {
        seedDump(dir, 25, { content: `PGDMP${"x".repeat(100)}` });
        seedDump(dir, 1, { content: `PGDMP${"x".repeat(20)}` });
      },
      /smaller/,
    ],
    [
      "as small as the one before, but not as the good one before that",
      (dir) => {
        seedDump(dir, 49, { content: `PGDMP${"x".repeat(100)}` });
        seedDump(dir, 25, { content: `PGDMP${"x".repeat(20)}` });
        seedDump(dir, 1, { content: `PGDMP${"x".repeat(20)}` });
      },
      /smaller/,
    ],
  ];
  for (const [label, seed, reason] of cases) {
    withStub(({ dir, backups, env }) => {
      writeFile(backups, "notes.txt", "x");
      seed(backups);
      const result = run("check-backups.sh", ["--dir", backups, "--max-age-hours", "26"], env);
      assert.equal(result.status, 1, `${label}: ${result.output}`);
      assert.match(result.stderr, reason, label);
      assert.ok(dir);
    });
  }
});

test("checkBackups_badArguments_exitTwo", () => {
  withStub(({ backups, env }) => {
    for (const args of [[], ["--dir", backups], ["--dir", backups, "--max-age-hours", "x"], ["--max-age-hours", "26"]]) {
      assert.equal(run("check-backups.sh", args, env).status, 2, args.join(" "));
    }
  });
});

const seedRestore = (dir, options) => join(dir, "dumps", seedDump(join(dir, "dumps"), 1, options));

test("restoreDb_checksumDiffers_refusedBeforeDocker", () => {
  withStub(({ dir, env, calls }) => {
    const dump = seedRestore(dir, { sum: sha256("other") });
    const result = run("restore-db.sh", [...COMPOSE, "--dump", dump], env);
    assert.equal(result.status, 1, result.output);
    assert.match(result.stderr, /checksum/);
    assert.deepEqual(calls(), []);
  });
});

test("restoreDb_serviceUnreachableOrCreateFails_exitsOneRestoresNothing", () => {
  for (const [variable, reason, expected] of [
    ["STUB_UNREACHABLE", /cannot reach/, 1],
    ["STUB_CREATEDB_FAIL", /could not create/, 2],
  ]) {
    withStub(({ dir, env, kinds }) => {
      const result = run("restore-db.sh", [...COMPOSE, "--dump", seedRestore(dir)], { ...env, [variable]: "1" });
      assert.equal(result.status, 1, result.output);
      assert.match(result.stderr, reason);
      assert.deepEqual(kinds(), ["pg_database", "createdb"].slice(0, expected), "nothing restored, nothing dropped");
    });
  }
});

test("restoreDb_restoreFails_errorShownWithoutRowValues", () => {
  withStub(({ dir, env }) => {
    const result = run("restore-db.sh", [...COMPOSE, "--dump", seedRestore(dir)], { ...env, STUB_RESTORE_FAIL: "1" });
    assert.equal(result.status, 1, result.output);
    assert.match(result.stderr, /pg_restore: error: could not execute query/);
    assert.match(result.stderr, /invalid input syntax for type bigint/);
    assert.doesNotMatch(result.output, /someone@example\.com|0912345678/);
  });
});

test("restoreDb_compare_sameFingerprintPasses_otherFailsAndDrops", () => {
  withStub(({ dir, env, kinds }) => {
    const same = writeFile(dir, "same.txt", FINGERPRINT);
    const passed = run("restore-db.sh", [...COMPOSE, "--dump", seedRestore(dir), "--compare", same], env);
    assert.equal(passed.status, 0, passed.output);
    assert.match(passed.stdout, /matches/);
    assert.deepEqual(kinds(), ["pg_database", "createdb", "pg_restore", "query_to_xml", "fingerprint", "dropdb"]);
  });
  withStub(({ dir, env, kinds }) => {
    const other = writeFile(dir, "other.txt", FINGERPRINT.replace("users 7", "users 8"));
    const failed = run("restore-db.sh", [...COMPOSE, "--dump", seedRestore(dir), "--compare", other], env);
    assert.equal(failed.status, 1, failed.output);
    assert.match(failed.stderr, /public\.users 8/);
    assert.equal(kinds().at(-1), "dropdb");
  });
});

test("restoreDb_compareFileMissingOrEmpty_refusedBeforeDocker", () => {
  withStub(({ dir, env, calls }) => {
    const dump = seedRestore(dir);
    for (const file of [join(dir, "absent.txt"), writeFile(dir, "empty.txt", "")]) {
      const result = run("restore-db.sh", [...COMPOSE, "--dump", dump, "--compare", file], env);
      assert.equal(result.status, 1, result.output);
      assert.match(result.stderr, /fingerprint/);
    }
    assert.deepEqual(calls(), []);
  });
});

test("restoreDb_intoEmptyLive_restoresInOneTransactionNeverCreatesOrDrops", () => {
  withStub(({ dir, env, calls, kinds, stdin }) => {
    const result = run("restore-db.sh", [...COMPOSE, "--dump", seedRestore(dir), "--into-empty-live"], env);
    assert.equal(result.status, 0, result.output);
    assert.deepEqual(kinds(), ["live-state", "pg_restore", "query_to_xml"]);
    assert.match(calls()[1], /--single-transaction/);
    assert.match(calls()[1], /\$POSTGRES_DB/);
    assert.equal(stdin(), "PGDMP fake dump");
    assert.match(result.stdout, /tables: 2/);
  });
  withStub(({ dir, env, kinds }) => {
    const args = [...COMPOSE, "--dump", seedRestore(dir), "--into-empty-live"];
    const failed = run("restore-db.sh", args, { ...env, STUB_RESTORE_FAIL: "1" });
    assert.equal(failed.status, 1, failed.output);
    assert.deepEqual(kinds(), ["live-state", "pg_restore"], "the live database is never dropped");
  });
});

test("restoreDb_intoEmptyLive_databaseUsedOrInUse_refused", () => {
  for (const [state, reason] of [["used", /not empty/], ["sessions", /connected/], ["", /cannot/]]) {
    withStub(({ dir, env, kinds }) => {
      const args = [...COMPOSE, "--dump", seedRestore(dir), "--into-empty-live"];
      const result = run("restore-db.sh", args, { ...env, STUB_LIVE_STATE: state || " " });
      assert.equal(result.status, 1, `${state}: ${result.output}`);
      assert.match(result.stderr, reason);
      assert.deepEqual(kinds(), ["live-state"]);
    });
  }
});

test("restoreDb_intoEmptyLive_withScratchOptions_exitTwo", () => {
  withStub(({ dir, env, calls }) => {
    const dump = seedRestore(dir);
    for (const extra of [["--db", "restore_check"], ["--keep"]]) {
      const result = run("restore-db.sh", [...COMPOSE, "--dump", dump, "--into-empty-live", ...extra], env);
      assert.equal(result.status, 2, result.output);
    }
    assert.deepEqual(calls(), []);
  });
});

test("dbFingerprint_runsTheSqlInThePostgresService", () => {
  withStub(({ env, calls, stdin }) => {
    const live = run("db-fingerprint.sh", COMPOSE, env);
    assert.equal(live.status, 0, live.output);
    assert.equal(live.stdout, FINGERPRINT);
    assert.equal(stdin().replace(/\r/g, ""), readFileSync(script("db-fingerprint.sql"), "utf8").replace(/\r/g, ""));
    assert.equal(run("db-fingerprint.sh", [...COMPOSE, "--db", "restore_check"], env).status, 0);
    assert.match(calls()[1], /\nrestore_check\n/);
  });
});

test("dbFingerprint_failsOrPrintsNothing_exitsOne_badArgumentsTwo", () => {
  withStub(({ env }) => {
    assert.equal(run("db-fingerprint.sh", COMPOSE, { ...env, STUB_UNREACHABLE: "1" }).status, 1);
    assert.equal(run("db-fingerprint.sh", COMPOSE, { ...env, STUB_FINGERPRINT: "" }).status, 1);
    assert.equal(run("db-fingerprint.sh", [], env).status, 2);
    assert.equal(run("db-fingerprint.sh", [...COMPOSE, "--db", "Bad;Name"], env).status, 2);
  });
});

test("backupDb_clockWasAhead_neverRemovesTheDumpItWrote", () => {
  withStub(({ backups, env }) => {
    for (let day = 1; day <= 7; day += 1) writeFile(backups, `sunvibe-test-2099010${day}T193000Z.dump`, "old");
    const result = run("backup-db.sh", [...COMPOSE, "--dir", backups], env);
    assert.equal(result.status, 0, result.output);
    const wrote = result.stdout.match(/wrote .*\/(sunvibe-test-\S+\.dump)/)[1];
    assert.ok(existsSync(join(backups, wrote)), "tonight's dump is there");
  });
});

test("backupDb_nameWithoutARealDate_leftAloneAndNoFailure", () => {
  withStub(({ backups, env }) => {
    writeFile(backups, "sunvibe-test-20261340T000000Z.dump", "month 13");
    writeFile(backups, "sunvibe-test-2026abcdT000000Z.dump", "no digits");
    const result = run("backup-db.sh", [...COMPOSE, "--dir", backups, "--keep", "1", "--keep-weekly", "2"], env);
    assert.equal(result.status, 0, result.output);
    assert.equal(dumpsIn(backups).length, 3);
  });
});

test("backupDb_leftoverOfAKilledRun_removedOnlyWhenOld", () => {
  withStub(({ backups, env }) => {
    const old = writeFile(backups, ".sunvibe-test-20261101T193000Z.dump.partial", "half a dump");
    const running = writeFile(backups, ".sunvibe-test-20261102T193000Z.dump.partial", "another run writes it now");
    const dayAgo = new Date(Date.now() - 24 * 3600_000);
    utimesSync(old, dayAgo, dayAgo);
    const result = run("backup-db.sh", [...COMPOSE, "--dir", backups], env);
    assert.equal(result.status, 0, result.output);
    assert.ok(!existsSync(old), "personal data no retention rule would remove");
    assert.ok(existsSync(running));
  });
});

test("restoreDb_intoEmptyLive_compareDiffers_saysTheDataIsInPlace", () => {
  withStub(({ dir, env }) => {
    const other = writeFile(dir, "other.txt", FINGERPRINT.replace("users 7", "users 8"));
    const args = [...COMPOSE, "--dump", seedRestore(dir), "--into-empty-live", "--compare", other];
    const result = run("restore-db.sh", args, env);
    assert.equal(result.status, 1, result.output);
    assert.match(result.stderr, /restored data is in place/);
  });
});

test("rehearseRestore_projectOfTheShell_neverUsed", () => {
  withStub(({ env, projects }) => {
    // Compose prefers this variable to the name in the file: the rehearsal would remove that project's volume
    const result = run("rehearse-restore.sh", ["--image", "sunvibe-api:x"], {
      ...env,
      COMPOSE_PROJECT_NAME: "sunvibe-staging-local",
      STUB_UNREACHABLE: "1",
    });
    assert.equal(result.status, 1, result.output);
    assert.ok(projects().some((call) => call.includes(" down ")), "the clean-up ran");
    for (const call of projects()) {
      assert.match(call, /^sunvibe-rehearsal-[0-9-]+\|compose -p sunvibe-rehearsal-[0-9-]+ /);
    }
  });
});

const oneVolume = { STUB_VOLUMES: "sunvibe-test_pgdata\n" };

test("setAsideDb_copyIsTheSame_removesTheOriginalAndNeverReusesACopy", () => {
  withStub(({ calls, env }) => {
    const result = run("set-aside-db.sh", COMPOSE, { ...env, ...oneVolume });
    assert.equal(result.status, 0, result.output);
    const lines = calls().map((call) => call.trim().replace(/\n/g, " "));
    const at = (text) => lines.findIndex((line) => line.includes(text));
    assert.ok(at(" down") >= 0 && at(" down") < at("run --rm"), "nothing writes during the copy");
    assert.doesNotMatch(lines.join("\n"), / down .*(-v|--volumes)/);
    const copy = lines[at("run --rm")];
    assert.match(copy, /sunvibe-test_pgdata:\/from:ro/);
    assert.match(copy, /sunvibe-test_pgdata_lost_\d{8}T\d{6}Z:\/to/);
    assert.match(copy, /ls -A \/to/, "a copy that holds something is never written over");
    assert.match(copy, /&& sync -f \/to && diff -r \/from \/to/, "on the disk before the original goes");
    assert.deepEqual(lines.filter((line) => line.startsWith("volume rm")), ["volume rm sunvibe-test_pgdata"]);
    assert.ok(at("run --rm") < at("volume rm"));
    assert.match(result.stdout, /sunvibe-test_pgdata_lost_\d{8}T\d{6}Z/);
  });
});

test("setAsideDb_copyFails_originalStays", () => {
  withStub(({ calls, env }) => {
    const result = run("set-aside-db.sh", COMPOSE, { ...env, ...oneVolume, STUB_COPY_FAIL: "1" });
    assert.equal(result.status, 1, result.output);
    assert.match(result.stderr, /not removed/);
    assert.match(result.stderr, /docker volume rm sunvibe-test_pgdata_lost_\d{8}T\d{6}Z/, "how to remove the incomplete copy");
    assert.ok(!calls().some((call) => call.startsWith("volume\nrm")));
  });
});

test("setAsideDb_noOrMoreThanOneVolume_stopsNothing", () => {
  for (const volumes of ["", "a_pgdata\nb_pgdata\n"]) {
    withStub(({ calls, env }) => {
      const result = run("set-aside-db.sh", COMPOSE, { ...env, STUB_VOLUMES: volumes });
      assert.equal(result.status, 1, result.output);
      assert.ok(!calls().some((call) => /\ndown\n|^run\n|^volume\nrm/.test(call)), result.output);
    });
  }
  withStub(({ env }) => assert.equal(run("set-aside-db.sh", [], env).status, 2));
});

test("testEnvCompose_databaseHealth_asksTheFinalServer", () => {
  // Without -h the check also passes on the temporary server that fills a new volume, and a restore would be cut off
  const compose = readFileSync(join(REPO_DIR, "docker", "test-env", "compose.yaml"), "utf8");
  assert.match(compose, /pg_isready -h 127\.0\.0\.1 /);
});

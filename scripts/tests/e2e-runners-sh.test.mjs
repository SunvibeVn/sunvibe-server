// Behavior of the bash E2E runners (scripts/dev/run-e2e-auth-api.sh and run-e2e-media-api.sh): the API they start sends
// its mail to Mailpit (SV-161), and what a runner started is gone afterwards. A runner runs from a copy in a temporary
// folder, with a stub docker first on PATH and a stub gradlew: no container, port or build. The PowerShell twin:
// e2e-runners-ps1.test.mjs. The Mailpit release that every place of the repository names is checked here too (SV-430).
import { test } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { chmodSync, copyFileSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { REPO_DIR, runHook, writeFile } from "./helpers.mjs";

const DOCKER = `#!/usr/bin/env bash
echo "$*" >> "$STUB_DOCKER_LOG"
if [ "$1" = rm ]; then echo "Error response from daemon: No such container" >&2; exit 1; fi
if [ "$1 $4" = "compose up" ] && [ -n "\${STUB_TERM:-}" ]; then kill -TERM "$PPID"; fi
if [ "$1" = run ] && [ -n "\${STUB_SIGNAL_AT_RUN:-}" ]; then kill -"$STUB_SIGNAL_AT_RUN" "$PPID"; fi
if [ "$1" = run ] && [ -n "\${STUB_RUN_FAILS:-}" ]; then echo "port is already allocated" >&2; exit 125; fi
`;

const GRADLEW = `#!/usr/bin/env bash
echo "mail $MAIL_HOST $MAIL_PORT $MAIL_SMTP_AUTH $MAIL_STARTTLS $MAIL_FROM"
echo "auth \${AUTH_PHONE_MODE:-} \${SMS_PROVIDER:-} \${AUTH_PHONE_LEGACY_LOGIN_UNTIL:-}"
`;

function run(name, env = {}) {
  const dir = mkdtempSync(join(tmpdir(), "sv-e2e-runner-"));
  try {
    mkdirSync(join(dir, "temp"));
    mkdirSync(join(dir, "repo", "scripts", "dev"), { recursive: true });
    const runner = join(dir, "repo", "scripts", "dev", name);
    copyFileSync(join(REPO_DIR, "scripts", "dev", name), runner);
    chmodSync(writeFile(dir, "bin/docker", DOCKER), 0o755);
    chmodSync(writeFile(dir, "repo/gradlew", GRADLEW), 0o755);
    const start = writeFile(dir, "start.sh", 'PATH="$(cd "$(dirname "$0")/bin" && pwd):$PATH" exec bash "$1"\n');
    const log = writeFile(dir, "docker.log", "");
    const result = runHook(start, {
      args: [runner.replaceAll("\\", "/")],
      env: { STUB_DOCKER_LOG: log.replaceAll("\\", "/"), TMPDIR: join(dir, "temp").replaceAll("\\", "/"), ...env },
    });
    return {
      status: result.status,
      output: result.stdout + result.stderr,
      docker: readFileSync(log, "utf8").trim().split("\n"),
      leftInTemp: readdirSync(join(dir, "temp")),
    };
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

test("mediaRunner_api_sendsItsMailToMailpit_andEverythingIsRemoved", () => {
  const result = run("run-e2e-media-api.sh");

  assert.equal(result.status, 0, result.output);
  assert.match(result.output, /^mail localhost 1025 false false e2e@sunvibe\.test$/m);
  assert.deepEqual(result.docker.map((call) => call.split(" ")[0]), ["compose", "rm", "run", "compose", "rm"],
    result.docker.join("\n"));
  assert.match(result.docker[2], /^run -d --rm --name sunvibe-e2e-mailpit -p 127\.0\.0\.1:1025:1025 -p 127\.0\.0\.1:8025:8025 axllent\/mailpit:/);
  assert.match(result.docker[3], / down$/);
  assert.match(result.docker[4], /^rm -f sunvibe-e2e-mailpit$/);
  assert.deepEqual(result.leftInTemp, [], "the store root is deleted");
});

test("mediaRunner_mailpitDoesNotStart_startsNoApiAndCleansUp", () => {
  const result = run("run-e2e-media-api.sh", { STUB_RUN_FAILS: "1" });

  assert.notEqual(result.status, 0, result.output);
  assert.doesNotMatch(result.output, /^mail /m);
  assert.match(result.docker.at(-2), / down$/);
  assert.deepEqual(result.leftInTemp, []);
});

test("mediaRunner_stoppedWhileItStarts_cleansUpOnceAndGoesNoFurther", () => {
  const result = run("run-e2e-media-api.sh", { STUB_TERM: "1" });

  assert.equal(result.status, 143, result.output);
  assert.deepEqual(result.docker.map((call) => call.split(" ")[0]), ["compose", "compose", "rm"],
    result.docker.join("\n"));
  assert.doesNotMatch(result.output, /^mail /m);
  assert.deepEqual(result.leftInTemp, []);
});

test("authRunner_api_sendsItsMailToMailpit_andMailpitIsRemoved", () => {
  const result = run("run-e2e-auth-api.sh");

  assert.equal(result.status, 0, result.output);
  assert.match(result.output, /^auth off log/m, "the phone channel and the SMS sender reach the API");
  assert.match(result.output, /^mail localhost 1025 false false e2e@sunvibe\.test$/m);
  assert.match(result.docker[1], /^run -d --rm --name sunvibe-e2e-mailpit -p 127\.0\.0\.1:1025:1025 -p 127\.0\.0\.1:8025:8025 axllent\/mailpit:/);
  assert.deepEqual(result.docker.map((call) => call.split(" ")[0]), ["rm", "run", "rm"], result.docker.join("\n"));
});

for (const [signal, status] of [["TERM", 143], ["INT", 130]]) {
  test(`authRunner_stoppedWhileItStarts_cleansUpOnceAndGoesNoFurther (${signal})`, () => {
    const result = run("run-e2e-auth-api.sh", { STUB_SIGNAL_AT_RUN: signal });

    assert.equal(result.status, status, result.output);
    assert.deepEqual(result.docker.map((call) => call.split(" ")[0]), ["rm", "run", "rm"], result.docker.join("\n"));
    assert.doesNotMatch(result.output, /^mail /m);
  });
}

// One release, by tag and digest, wherever a script or a guide starts Mailpit: a place left behind keeps its known flaws
test("mailpitImage_everyPlaceThatNamesIt_pinsTheSameTagAndDigest", () => {
  const found = spawnSync("git", ["grep", "--no-line-number", "--no-column", "--no-color", "-oE",
    "axllent/mailpit[^[:space:]'\"`]*", "--", ".", ":!scripts/tests"], { cwd: REPO_DIR, encoding: "utf8" });
  const pins = found.stdout.trim().split("\n").map((line) => line.split(/:(.*)/));

  for (const file of ["scripts/dev/run-e2e-auth-api.ps1", "scripts/dev/run-e2e-auth-api.sh",
    "scripts/dev/run-e2e-media-api.ps1", "scripts/dev/run-e2e-media-api.sh", "scripts/ops/README.md"]) {
    assert.ok(pins.some(([path]) => path === file), `${file} names the image\n${found.stdout}${found.stderr}`);
  }
  assert.match(pins[0][1], /^axllent\/mailpit:v\d+\.\d+\.\d+@sha256:[0-9a-f]{64}$/);
  assert.deepEqual(pins.filter(([, image]) => image !== pins[0][1]), [], "every place names the same release");
});

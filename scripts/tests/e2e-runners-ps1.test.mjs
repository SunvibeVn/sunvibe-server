// Behavior of the PowerShell E2E runners (scripts/dev/run-e2e-auth-api.ps1 and run-e2e-media-api.ps1) on Windows
// PowerShell 5.1 (SV-137), where a line on stderr of a native program that is redirected stops a script that runs with
// $ErrorActionPreference = 'Stop': a missing container, Docker's progress lines and a warning of Gradle must not stop
// them, and the log the phone suites read (sunvibe-ui e2e/support/sms-log.ts) is UTF-8.
// The runners run from a copy in a temporary folder, with a stub docker first on PATH and a stub gradlew.bat: no
// container, port or build. Windows only: elsewhere the .sh runners are used.
import { test } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { copyFileSync, existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { delimiter, join } from "node:path";
import { REPO_DIR, writeFile } from "./helpers.mjs";

const skip = process.platform === "win32" ? false : "Windows PowerShell 5.1 exists on Windows only";

/** Every call is logged; removing a container that does not exist fails on stderr, compose reports on stderr. */
const DOCKER = `@echo off
echo %*>> "%STUB_DOCKER_LOG%"
if "%1"=="rm" goto rm
if "%1"=="compose" goto compose
if "%1%STUB_RUN_FAILS%"=="run1" goto refused
echo 0123456789ab
exit /b 0
:rm
echo Error response from daemon: No such container: %3 1>&2
exit /b 1
:compose
echo  Container media-processor  Working 1>&2
exit /b 0
:refused
echo port is already allocated 1>&2
exit /b 125
`;

const GRADLEW = `@echo off
echo first line of the API
echo mail %MAIL_HOST% %MAIL_PORT% %MAIL_SMTP_AUTH% %MAIL_STARTTLS% %MAIL_FROM%
if defined STUB_SHOW_AUTH echo auth %AUTH_PHONE_MODE% %SMS_PROVIDER% %AUTH_PHONE_LEGACY_LOGIN_UNTIL%
echo WARNING: a warning of the build 1>&2
echo SMS code 123456
exit /b 0
`;

function run(runner, args = [], { extraEnv = {}, callerScript = null } = {}) {
  const dir = mkdtempSync(join(tmpdir(), "sv-e2e-runner-"));
  try {
    const temp = join(dir, "temp");
    mkdirSync(temp);
    mkdirSync(join(dir, "repo", "scripts", "dev"), { recursive: true });
    copyFileSync(join(REPO_DIR, "scripts", "dev", runner), join(dir, "repo", "scripts", "dev", runner));
    writeFile(dir, "bin/docker.cmd", DOCKER.replaceAll("\n", "\r\n"));
    writeFile(dir, "repo/gradlew.bat", GRADLEW.replaceAll("\n", "\r\n"));
    const dockerLog = join(dir, "docker.log");
    // Windows names the variable Path: one key only, or the child sees either of the two
    const env = Object.fromEntries(Object.entries(process.env).filter(([key]) => key.toUpperCase() !== "PATH"));
    const script = join(dir, "repo", "scripts", "dev", runner);
    const command = callerScript ? [writeFile(dir, "caller.ps1", callerScript), script] : [script, ...args];
    const result = spawnSync("powershell.exe", ["-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File",
      ...command], {
      encoding: "utf8",
      env: { ...env, PATH: join(dir, "bin") + delimiter + process.env.PATH, STUB_DOCKER_LOG: dockerLog, TEMP: temp,
        TMP: temp, ...extraEnv },
    });
    if (result.error) throw result.error;
    const apiLog = join(dir, "repo", "build", "e2e-auth-api.log");
    return {
      status: result.status,
      output: result.stdout + result.stderr,
      docker: existsSync(dockerLog) ? readFileSync(dockerLog, "utf8").trim().split(/\r?\n/) : [],
      apiLog: existsSync(apiLog) ? readFileSync(apiLog) : null,
      leftInTemp: readdirSync(temp).filter((name) => name.startsWith("sunvibe-e2e-media")),
    };
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

test("authRunner_noMailpitContainerYet_startsItRunsTheApiAndRemovesIt", { skip }, () => {
  const result = run("run-e2e-auth-api.ps1", ["on"]);

  assert.equal(result.status, 0, result.output);
  assert.deepEqual(result.docker.map((call) => call.split(" ")[0]), ["rm", "run", "rm"], result.output);
  assert.match(result.output, /SMS code 123456/, "what the API prints stays visible");
  assert.match(result.output, /stopped; Mailpit removed/);
});

test("authRunner_apiLog_isUtf8AndHoldsBothStreams", { skip }, () => {
  const { apiLog, output } = run("run-e2e-auth-api.ps1");

  assert.ok(apiLog, output);
  assert.deepEqual(apiLog.toString("utf8").trim().split(/\r?\n/).map((line) => line.trim()),
    ["first line of the API", "mail localhost 1025 false false e2e@sunvibe.test", "WARNING: a warning of the build", "SMS code 123456"]);
});

test("mediaRunner_composeReportsOnStderr_stillCleansUp", { skip }, () => {
  const result = run("run-e2e-media-api.ps1");

  assert.equal(result.status, 0, result.output);
  assert.deepEqual(result.docker.map((call) => call.split(" ")[0]), ["compose", "rm", "run", "compose", "rm"],
    result.docker.join("\n"));
  assert.match(result.docker[3], / down$/);
  assert.deepEqual(result.leftInTemp, [], "the store root is deleted");
  assert.match(result.output, /survey-media e2e: stopped/);
});

// The owner notice of the inventory intake is a mail (SV-161): without a sender address it never left the API
test("mediaRunner_api_sendsItsMailToMailpit", { skip }, () => {
  const result = run("run-e2e-media-api.ps1");

  assert.match(result.output, /mail localhost 1025 false false e2e@sunvibe\.test/);
  assert.match(result.docker[2], /^run -d --rm --name sunvibe-e2e-mailpit -p 127\.0\.0\.1:1025:1025 -p 127\.0\.0\.1:8025:8025 axllent\/mailpit:/);
  assert.match(result.docker[4], /^rm -f sunvibe-e2e-mailpit$/);
});

test("mediaRunner_mailpitDoesNotStart_startsNoApiAndCleansUp", { skip }, () => {
  const result = run("run-e2e-media-api.ps1", [], { extraEnv: { STUB_RUN_FAILS: "1" } });

  assert.notEqual(result.status, 0, result.output);
  assert.doesNotMatch(result.output, /first line of the API/);
  assert.deepEqual(result.docker.map((call) => call.split(" ")[0]), ["compose", "rm", "run", "compose", "rm"],
    result.docker.join("\n"));
  assert.deepEqual(result.leftInTemp, []);
});

// A later bootRun in the same window must not send its mail to a Mailpit that is gone
test("mediaRunner_ends_theMailSettingsOfTheCallerAreBack", { skip }, () => {
  const result = run("run-e2e-media-api.ps1", [], {
    callerScript: "$env:MAIL_HOST = $null; $env:MAIL_FROM = 'mine'; & $args[0]; "
      + "Write-Host \"after [$env:MAIL_HOST] [$env:MAIL_FROM]\"\r\n",
  });

  assert.match(result.output, /mail localhost 1025 false false e2e@sunvibe\.test/);
  assert.match(result.output, /after \[\] \[mine\]/);
});

// The same for the auth runner, whose settings reach further: a phone channel left on changes every later start (SV-430)
test("authRunner_ends_theSettingsOfTheCallerAreBack", { skip }, () => {
  const names = ["AUTH_PHONE_MODE", "AUTH_PHONE_LEGACY_LOGIN_UNTIL", "SMS_PROVIDER", "MAIL_HOST", "MAIL_PORT",
    "MAIL_SMTP_AUTH", "MAIL_STARTTLS", "MAIL_FROM"];
  const result = run("run-e2e-auth-api.ps1", [], {
    extraEnv: { STUB_SHOW_AUTH: "1" },
    callerScript: names.map((name) => `$env:${name} = $null; `).join("") + "$env:MAIL_FROM = 'mine'; "
      + "& $args[0] legacy-login; "
      + `Write-Host "after ${names.map((name) => `[$env:${name}]`).join("")}"\r\n`,
  });

  assert.match(result.output, /mail localhost 1025 false false e2e@sunvibe\.test/);
  assert.match(result.output, /auth legacy-login log \d{4}-\d\d-\d\dT/, "the phone channel and the SMS sender reach the API");
  assert.match(result.output, /after \[\]\[\]\[\]\[\]\[\]\[\]\[\]\[mine\]/);
});

// The clean-up can fail too, for example without docker on PATH: the settings come back all the same
test("authRunner_dockerIsMissing_theSettingsOfTheCallerAreBack", { skip }, () => {
  const result = run("run-e2e-auth-api.ps1", [], {
    callerScript: "$env:SMS_PROVIDER = $null; $env:MAIL_FROM = 'mine'; $env:PATH = \"$env:SystemRoot\\System32\"; "
      + "try { & $args[0] } catch { Write-Host 'refused' }; Write-Host \"after [$env:SMS_PROVIDER] [$env:MAIL_FROM]\"\r\n",
  });

  assert.match(result.output, /refused/);
  assert.match(result.output, /after \[\] \[mine\]/);
});

// Behavior of scripts/ci/check-debian-pins.sh (SV-220): 0 when no package of an image is behind Debian,
// 1 with the names when one is, 2 when it could not tell. The image Dockerfiles install from a dated snapshot, so this
// check alone says that a fix is out: anything unclear must be red. A stub `docker` first on PATH stands in for Docker;
// the comparison inside the image runs for real in the weekly job, first against an image known to be behind.
import { test } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdtempSync, readdirSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { delimiter, join } from "node:path";
import { findBash, REPO_DIR, writeFile } from "./helpers.mjs";

const read = (...path) => readFileSync(join(REPO_DIR, ...path), "utf8").replace(/\r\n/g, "\n");
const INSTALLS = "FROM debian:trixie-slim\nRUN apt-get install -y \\\n      libvips42t64=8.16.1-1 \\\n      libstdc++6=14.2.0-19\n";
// The packages of the image, of the security archive and of the stable archive
const CURRENT = "compared 120 900 7000";
const LIBC = "behind libc6 2.41-12+deb13u4 2.41-12+deb13u6";
const BASE_FILES = "behind base-files 13.8+deb13u7 13.8+deb13u8";
const KNOWN_BEHIND = `${BASE_FILES}\n${LIBC}\n${CURRENT}`;

/** Runs the check over `files`; `answers` maps an image's folder name (or `known`) to what the container prints. */
function check(answers, { files = { "docker/one/Dockerfile": INSTALLS }, env = {} } = {}) {
  const dir = mkdtempSync(join(tmpdir(), "sv-pins-"));
  try {
    writeFile(dir, "scripts/ci/check-debian-pins.sh", read("scripts", "ci", "check-debian-pins.sh"));
    for (const [path, content] of Object.entries(files)) writeFile(dir, path, content);
    for (const [name, answer] of Object.entries({ known: KNOWN_BEHIND, ...answers })) writeFile(dir, `answers/${name}`, `${answer}\n`);
    writeFile(
      dir,
      "bin/docker",
      [
        "#!/usr/bin/env bash",
        'case "$1 $*" in',
        '  build*) [ -z "${STUB_BUILD_FAIL:-}" ] ;;',
        '  run*sunvibe-debian-pins:*) all="$*"; name="${all#*sunvibe-debian-pins:}"; cat "answers/${name%% *}" ;;',
        "  run*@sha256:*) cat answers/known ;;",
        "esac",
        "",
      ].join("\n"),
    );
    spawnSync("chmod", ["+x", join(dir, "bin", "docker")]);
    const result = spawnSync(findBash(), [join(dir, "scripts", "ci", "check-debian-pins.sh")], {
      encoding: "utf8",
      env: { ...process.env, GITHUB_ACTIONS: "", PATH: `${join(dir, "bin")}${delimiter}${process.env.PATH}`, ...env },
    });
    if (result.error) throw result.error;
    return { status: result.status, output: result.stdout + result.stderr };
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

test("nothingBehind_passes", () => {
  const { status, output } = check({ one: CURRENT });
  assert.equal(status, 0, output);
  assert.match(output, /^ok docker\/one\/Dockerfile/m);
});

test("packagesBehind_failWithTheirNames_andSayWhichArePinned", () => {
  const { status, output } = check(
    { one: `behind libheif1 1.23.6-2 1.23.7-2\nbehind libstdc++6 14.2.0-19 14.2.0-20\n${CURRENT}` },
    { env: { GITHUB_ACTIONS: "true" } },
  );
  assert.equal(status, 1, output);
  assert.match(output, /^BEHIND docker\/one\/Dockerfile: libheif1 1\.23\.6-2, Debian has 1\.23\.7-2$/m);
  assert.match(output, /^BEHIND docker\/one\/Dockerfile: libstdc\+\+6 14\.2\.0-19, Debian has 14\.2\.0-20 \(pinned\)$/m);
  assert.match(output, /^::error file=docker\/one\/Dockerfile::.*: libheif1 libstdc\+\+6$/m);
});

test("everyImage_isAskedAndNamed", () => {
  const files = { "docker/one/Dockerfile": INSTALLS, "docker/two/Dockerfile": INSTALLS, "docker/jar/Dockerfile": "FROM scratch\n" };
  const behind = `behind libvips42t64 8.16.1-1 8.16.1-2\n${CURRENT}`;
  for (const answers of [{ one: behind, two: CURRENT }, { one: CURRENT, two: behind }]) {
    const { status, output } = check(answers, { files });
    assert.equal(status, 1, output);
    assert.match(output, /^BEHIND docker\/(one|two)\/Dockerfile: libvips42t64 /m);
    assert.match(output, /^ok docker\/(one|two)\/Dockerfile/m);
    assert.doesNotMatch(output, /docker\/jar/);
  }
});

test("anImageKnownToBeBehindThatPasses_isABlindCheck", () => {
  // libc6 has its fix in the security archive, base-files in the stable archive alone
  for (const [known, missed] of [[CURRENT, "libc6"], [`${LIBC}\n${CURRENT}`, "base-files"], [`${BASE_FILES}\n${CURRENT}`, "libc6"]]) {
    const { status, output } = check({ known, one: CURRENT });
    assert.equal(status, 2, output);
    assert.match(output, new RegExp(`${missed} .*blind`));
  }
});

test("anAnswerThatIsNotWhole_isNeverAPass", () => {
  for (const one of ["", "compared 0 900 7000", "compared 120 0 7000", "compared 120 900 0", "compared 120 900", "behind libvips42t64 1 2"]) {
    const { status, output } = check({ one });
    assert.equal(status, 2, `${JSON.stringify(one)}: ${output}`);
  }
});

test("aBuildThatFails_orNoDockerfileAtAll_isNeverAPass", () => {
  assert.equal(check({ one: CURRENT }, { env: { STUB_BUILD_FAIL: "1" } }).status, 2);
  assert.equal(check({}, { files: { "docker/jar/Dockerfile": "FROM scratch\n" } }).status, 2);
});

// A Dockerfile that took packages from the live archive would turn every pull request red on the day of a Debian fix
test("everyImageDockerfileThatInstallsPackages_usesOneDatedSnapshot", () => {
  const files = readdirSync(join(REPO_DIR, "docker"), { withFileTypes: true })
    .filter((entry) => entry.isDirectory() && readdirSync(join(REPO_DIR, "docker", entry.name)).includes("Dockerfile"))
    .map((entry) => ({ name: entry.name, text: read("docker", entry.name, "Dockerfile") }))
    .filter(({ text }) => /\bapt(-get)?\b[^&|;]*\binstall\b/.test(text));
  assert.deepEqual(files.map(({ name }) => name).filter((name) => name.startsWith("media-")).sort(), ["media-fixtures", "media-processor"]);
  const dates = files.map(({ name, text }) => {
    const date = /^ARG DEBIAN_SNAPSHOT=(\d{8}T\d{6}Z)$/m.exec(text)?.[1];
    assert.ok(date, name);
    assert.match(text, /^FROM debian[:@]/m, `${name}: the check finds its images by this line`);
    assert.match(text, /snapshot\.debian\.org\/archive\/\\1\/\$\{DEBIAN_SNAPSHOT\}/, name);
    return date;
  });
  assert.equal(new Set(dates).size, 1, `one date for all: ${dates}`);
});

test("theWeeklyJob_runsByTheClockAndByHand_andOnNoPullRequest", () => {
  const text = read(".github", "workflows", "debian-pins.yml");
  assert.match(text, /^on:\n {2}schedule:\n(?: {4}#.*\n)* {4}- cron: "\d+ \d+ \* \* \d"\n {2}workflow_dispatch:\n\n/m);
  assert.match(text, /^permissions:\n {2}contents: read\n\n/m);
  assert.doesNotMatch(text, /continue-on-error|\bsecrets\b|\|\| true/);
  for (const [, action, comment] of text.matchAll(/uses: (\S+)(.*)$/gm)) assert.match(`${action}${comment}`, /@[0-9a-f]{40} # v\d/);
  assert.match(text, /run: bash scripts\/ci\/check-debian-pins\.sh$/m);
});

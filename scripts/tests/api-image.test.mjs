// Behavior of the API image scripts (SV-218):
// - scripts/ops/build-api-image.sh [<image>] builds docker/api/Dockerfile from a clean checkout, names the commit in the
//   image and runs check-api-image.sh on it;
// - scripts/ops/check-api-image.sh <image> [<commit>] refuses an image that names no commit or another one, runs as root,
//   carries a value that looks like a secret, or whose jar the process could change.
// Temporary folders and repos only; a stub `docker` first on PATH stands in for Docker.
import { test } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { existsSync, readFileSync } from "node:fs";
import { delimiter, join } from "node:path";
import { findBash, git, makeRepo, REPO_DIR, writeFile } from "./helpers.mjs";

const read = (...path) => readFileSync(join(REPO_DIR, ...path), "utf8").replace(/\r\n/g, "\n");
const COMMIT = "a".repeat(40);
const GOOD = {
  STUB_REVISION: COMMIT,
  STUB_USER: "10001:10001",
  STUB_ENV: "PATH=/usr/bin\nJAVA_HOME=/opt/java/openjdk\nJAVA_VERSION=jdk-21.0.13+9",
  STUB_HISTORY: "COPY /src/app.jar /opt/sunvibe/app.jar\nARG GIT_COMMIT=unknown",
  STUB_INSIDE: "uid 10001\njar 0:0 444\nfiles app.jar",
};

/** A repo with the two scripts, a Dockerfile and a stub docker that answers for one image. */
function withRepo(fn) {
  const repo = makeRepo({
    "scripts/ops/build-api-image.sh": read("scripts", "ops", "build-api-image.sh"),
    "scripts/ops/check-api-image.sh": read("scripts", "ops", "check-api-image.sh"),
    "docker/api/Dockerfile": "FROM scratch\n",
    ".gitattributes": "* text=auto eol=lf\n",
  });
  try {
    // Executable in the commit, as in this repo: build-api-image.sh runs the other script
    const script = "scripts/ops/check-api-image.sh";
    spawnSync("chmod", ["+x", join(repo.dir, script)]);
    git(repo.dir, "update-index", "--chmod=+x", script);
    git(repo.dir, "commit", "-q", "-m", "executable");
    const bin = join(repo.dir, "..", "bin");
    const log = join(repo.dir, "..", "calls.log").replace(/\\/g, "/");
    writeFile(
      bin,
      "docker",
      [
        "#!/usr/bin/env bash",
        `printf '%s\\n' "$*" >> '${log}'`,
        'case "$*" in',
        '  build*) cat > "$STUB_CONTEXT"; [ -z "${STUB_BUILD_FAIL:-}" ] || exit 1 ;;',
        '  *"image inspect"*Labels}}*) printf "%s\\n" "${STUB_LABELS:-}" ;;',
        '  *"image inspect"*revision*) printf "%s\\n" "$STUB_REVISION" ;;',
        '  *"image inspect"*Config.User*) printf "%s\\n" "$STUB_USER" ;;',
        '  *"image inspect"*Config.Env*) printf "%s\\n" "$STUB_ENV" ;;',
        '  *"image inspect"*) [ -z "${STUB_NO_IMAGE:-}" ] || exit 1; echo sha256:1 ;;',
        '  history*) printf "%s\\n" "$STUB_HISTORY" ;;',
        '  run*) printf "%s\\n" "$STUB_INSIDE" ;;',
        "esac",
        "",
      ].join("\n"),
    );
    spawnSync("chmod", ["+x", join(bin, "docker")]);
    const context = join(repo.dir, "..", "context.tar").replace(/\\/g, "/");
    const calls = () => (existsSync(log) ? readFileSync(log, "utf8").trim().split(/\r?\n/) : []);
    const run = (name, args, env = {}) => {
      const result = spawnSync(findBash(), [join(repo.dir, "scripts", "ops", name), ...args], {
        encoding: "utf8",
        input: "",
        env: { ...process.env, PATH: `${bin}${delimiter}${process.env.PATH}`, STUB_CONTEXT: context, ...GOOD, ...env },
      });
      if (result.error) throw result.error;
      return { status: result.status, stdout: result.stdout, stderr: result.stderr, output: result.stdout + result.stderr };
    };
    return fn({ dir: repo.dir, run, calls, context, head: git(repo.dir, "rev-parse", "HEAD") });
  } finally {
    repo.cleanup();
  }
}

test("buildApiImage_cleanCheckout_namesTheCommitAndChecksTheImage", () => {
  withRepo(({ dir, run, calls, head, context }) => {
    // A file only this machine ignores is not part of the commit, so it must not reach the image
    writeFile(dir, ".git/info/exclude", "local-only.yml\n");
    writeFile(dir, "local-only.yml", "x");
    const result = run("build-api-image.sh", [], { STUB_REVISION: head });
    assert.equal(result.status, 0, result.output);
    const build = calls().find((call) => call.startsWith("build"));
    assert.match(build, new RegExp(`--build-arg GIT_COMMIT=${head}`));
    // Other tools take an image by its commit name as it is: that name comes only after the check
    assert.match(build, new RegExp(`-t sunvibe-api:unchecked-${head.slice(0, 12)}`));
    assert.match(build, /docker\/api\/Dockerfile/);
    const sent = readFileSync(context, "latin1");
    assert.ok(sent.includes("docker/api/Dockerfile") && !sent.includes("local-only.yml"), "the commit, nothing else");
    assert.ok(calls().some((call) => call.startsWith("run")), "the built image is checked");
    assert.match(result.stdout, new RegExp(`sunvibe-api:${head.slice(0, 12)}`));
  });
});

test("buildApiImage_changedOrUntrackedFile_refused", () => {
  for (const path of ["docker/api/Dockerfile", "new-file.txt"]) {
    withRepo(({ dir, run, calls }) => {
      writeFile(dir, path, "FROM changed\n");
      const result = run("build-api-image.sh", []);
      assert.equal(result.status, 1, result.output);
      assert.match(result.stderr, /uncommitted/);
      assert.deepEqual(calls(), []);
    });
  }
});

test("buildApiImage_buildOrCheckFails_exitsOneAndTagsNothing", () => {
  withRepo(({ run, calls, head }) => {
    assert.equal(run("build-api-image.sh", ["x:deploy"], { STUB_REVISION: head, STUB_BUILD_FAIL: "1" }).status, 1);
    assert.equal(run("build-api-image.sh", ["x:deploy"], { STUB_REVISION: head, STUB_USER: "" }).status, 1);
    assert.ok(!calls().some((call) => call.startsWith("tag")), "a name to deploy never moves to a failed image");
    const unchecked = `sunvibe-api:unchecked-${head.slice(0, 12)}`;
    assert.equal(run("build-api-image.sh", ["x:deploy"], { STUB_REVISION: head }).status, 0);
    assert.deepEqual(
      calls().filter((call) => call.startsWith("tag")).map((call) => call.trim()),
      [`tag ${unchecked} sunvibe-api:${head.slice(0, 12)}`, `tag ${unchecked} x:deploy`],
    );
    assert.equal(run("build-api-image.sh", ["a", "b"]).status, 2);
    assert.equal(run("build-api-image.sh", ["--push"]).status, 2);
  });
});

test("checkApiImage_goodImage_passes", () => {
  withRepo(({ run, calls }) => {
    for (const args of [["sunvibe-api:x"], ["sunvibe-api:x", COMMIT]]) {
      const result = run("check-api-image.sh", args);
      assert.equal(result.status, 0, result.output);
      assert.match(result.stdout, new RegExp(COMMIT));
    }
    const inside = calls().find((call) => call.startsWith("run"));
    assert.match(inside, /--rm/);
    assert.match(inside, /--network none/);
  });
});

test("checkApiImage_eachFault_refusedWithItsReason", () => {
  const planted = "made-up-value-to-find";
  for (const [label, env, args, reason] of [
    ["no revision", { STUB_REVISION: "" }, [], /names no commit/],
    ["revision unknown", { STUB_REVISION: "unknown" }, [], /names no commit/],
    ["other commit", {}, ["b".repeat(40)], /was built from/],
    ["no user", { STUB_USER: "" }, [], /root/],
    ["root by number", { STUB_USER: "0:0" }, [], /root/],
    ["user by name", { STUB_USER: "sunvibe" }, [], /number/],
    ["runs as root anyway", { STUB_INSIDE: GOOD.STUB_INSIDE.replace("uid 10001", "uid 0") }, [], /root/],
    ["writable jar", { STUB_INSIDE: GOOD.STUB_INSIDE.replace("0:0 444", "10001:10001 644") }, [], /jar/],
    ["another file", { STUB_INSIDE: GOOD.STUB_INSIDE + " test.env" }, [], /only app\.jar/],
    ["secret in env", { STUB_ENV: `JWT_SECRET=${planted}` }, [], /JWT_SECRET/],
    ["password in env", { STUB_ENV: `DB_PASSWORD=${planted}` }, [], /DB_PASSWORD/],
    ["lower-case build arg", { STUB_HISTORY: `ARG npm_token=${planted}` }, [], /npm_token/],
    ["password as a JVM property", { STUB_ENV: `JAVA_TOOL_OPTIONS=-Xmx1g -Dspring.mail.password=${planted}` }, [], /spring\.mail\.password/],
    ["password in a URL", { STUB_ENV: `DB_URL=postgresql://user:${planted}@db/x` }, [], /URL with a password/],
    ["secret label", { STUB_LABELS: `api_token=${planted}` }, [], /api_token/],
    ["secret build arg", { STUB_HISTORY: `ARG MAIL_PASSWORD=${planted}` }, [], /build history/],
    ["no image", { STUB_NO_IMAGE: "1" }, [], /no image/],
  ]) {
    withRepo(({ run }) => {
      const result = run("check-api-image.sh", ["sunvibe-api:x", ...args], env);
      assert.equal(result.status, 1, `${label}: ${result.output}`);
      assert.match(result.stderr, reason, label);
      assert.ok(!result.output.includes(planted), "a value is never printed");
    });
  }
});

test("checkApiImage_badArguments_exitTwo", () => {
  withRepo(({ run }) => {
    for (const args of [[], ["x", "short"], ["x", COMMIT, "y"], ["--x"]]) {
      assert.equal(run("check-api-image.sh", args).status, 2, args.join(" "));
    }
  });
});

test("apiDockerfile_runtimeStage_namesTheCommitAndIsNotRoot", () => {
  const runtime = read("docker", "api", "Dockerfile").split(/^FROM /m).at(-1);
  assert.match(runtime, /^ARG GIT_COMMIT=unknown$/m);
  assert.match(runtime, /^LABEL org\.opencontainers\.image\.revision="?\$\{?GIT_COMMIT\}?"?$/m);
  assert.match(runtime, /^USER 10001:10001$/m);
});

test("buildApiImage_gitCannotReadTheState_refused", () => {
  withRepo(({ dir, run, calls }) => {
    writeFile(dir, ".git/index", "not an index");
    const result = run("build-api-image.sh", []);
    assert.notEqual(result.status, 0, result.output);
    assert.deepEqual(calls(), [], "nothing built from a state git cannot read");
  });
});

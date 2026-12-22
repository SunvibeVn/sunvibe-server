// The required check `build` can never be green, or skipped, while a part of the server build is not (SV-322): the
// workflow side of scripts/ci/check-test-parts.mjs.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { REPO_DIR } from "./helpers.mjs";

const text = readFileSync(join(REPO_DIR, ".github", "workflows", "ci.yml"), "utf8").replace(/\r\n/g, "\n");
const jobs = new Map([...text.slice(text.indexOf("\njobs:\n")).matchAll(/^ {2}([\w-]+):\n((?: {4}.*\n|\n| {2}#.*\n)+)/gm)].map(([, name, body]) => [name, body]));
/** The checks branch protection requires by their own name; every other job is a part of `build`. */
const REQUIRED = ["build", "migration-history", "real-clamd", "tooling-tests"];

test("theRequiredChecks_keepTheirJobs", () => {
  for (const name of REQUIRED) {
    assert.ok(jobs.has(name), name);
    assert.doesNotMatch(jobs.get(name), /^ {4}(?:name|strategy):/m, `${name}: a name or a matrix changes the name of the check`);
  }
});

test("build_needsEveryPartAndIsNeverSkipped", () => {
  const needs = /^ {4}needs: \[(.+)\]$/m.exec(jobs.get("build"))?.[1].split(", ").sort();
  assert.deepEqual(needs, [...jobs.keys()].filter((name) => !REQUIRED.includes(name)).sort());
  assert.match(jobs.get("build"), /^ {4}if: always\(\)$/m);
});

test("build_handsTheResultOfEachPartToTheCheck", () => {
  assert.match(jobs.get("build"), /run: node scripts\/ci\/check-test-parts\.mjs [^\n]+\n {8}env:\n {10}NEEDS: \$\{\{ toJSON\(needs\) \}\}\n/);
});

test("noPart_canPassOverAFailure", () => {
  assert.doesNotMatch(text, /continue-on-error/);
  assert.match(text, /^defaults:\n {2}run:\n {4}shell: bash\b/m, "`gradlew | tee` needs pipefail, which only an explicit bash has");
  assert.doesNotMatch(text, /^ +shell:(?! bash\b)/m);
});

test("theParts_togetherRunTheWholeBuild", () => {
  assert.match(jobs.get("checks"), /run: \.\/gradlew build -x :app:test --no-daemon /);
  assert.match(jobs.get("app-tests"), /plan-test-part\.mjs "\$PART" > build\/part\.txt &&\n +\.\/gradlew :app:test -PtestPart=build\/part\.txt --no-daemon\n +\} 2>&1 \| tee gradle\.log\n/);
  assert.match(jobs.get("checks"), /run: \.\/gradlew test --test-dry-run --no-daemon\n/);
});

// The parts upload their output, and the runner masks a secret in a log but not in a file
test("theWorkflow_hasNoSecretAndNoTokenThatWrites", () => {
  assert.doesNotMatch(text, /\bsecrets\b|pull_request_target|workflow_run/);
  assert.deepEqual(text.match(/^ *permissions:.*$/gm), ["permissions:"], "one block, for every job");
  assert.match(text, /^permissions:\n {2}contents: read\n\n/m);
});

test("everyAction_isPinnedToACommit", () => {
  const actions = [...text.matchAll(/uses: (\S+)(.*)$/gm)];
  assert.ok(actions.length > 0);
  for (const [, action, comment] of actions) assert.match(`${action}${comment}`, /@[0-9a-f]{40} # v\d/);
});

// The job `build` (SV-322): green only when every part succeeded and together they ran exactly the test classes the
// undivided `./gradlew test` would run. Autoflow hands the log of this job to a writer, so a red one says what failed.
import { test } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { REPO_DIR, writeFile } from "./helpers.mjs";

const SCRIPT = join(REPO_DIR, "scripts", "ci", "check-test-parts.mjs");
const GREEN = { "app-tests": { result: "success", outputs: {} }, checks: { result: "success", outputs: {} } };

const suite = (name, { tests = 1, skipped = 0, failure = "", out = "" } = {}) =>
  `<?xml version="1.0" encoding="UTF-8"?>\n<testsuite name="${name}" tests="${tests}" skipped="${skipped}" failures="${failure ? 1 : 0}" errors="0" timestamp="2026-12-22T00:00:00.000Z" hostname="h" time="1.5">\n` +
  `  <properties/>\n  <testcase name="works()" classname="${name}" time="0.1">${failure}</testcase>\n  <system-out><![CDATA[${out}]]></system-out>\n</testsuite>\n`;

/**
 * Runs the check on parts given as {artifact: {path: content}}; the classes of `list` are what the undivided run holds,
 * each with the number of tests in `listed` (else one).
 */
function check(parts, { list = [], listed = {}, needs = GREEN } = {}) {
  const dir = mkdtempSync(join(tmpdir(), "sv-parts-"));
  try {
    for (const name of list) writeFile(dir, `parts/test-list/app/build/test-results/test/TEST-${name}.xml`, suite(name, { tests: listed[name] ?? 1, skipped: listed[name] ?? 1 }));
    for (const [part, files] of Object.entries(parts)) for (const [path, content] of Object.entries(files)) writeFile(dir, `parts/${part}/${path}`, content);
    const run = spawnSync(process.execPath, [SCRIPT, join(dir, "parts"), join(dir, "out")], { encoding: "utf8", env: { ...process.env, NEEDS: JSON.stringify(needs), GITHUB_STEP_SUMMARY: "" } });
    const written = (name) => {
      try { return readFileSync(join(dir, "out", name), "utf8"); } catch { return null; }
    };
    return { status: run.status, output: run.stdout + run.stderr, wire: written("report.txt"), seconds: written("test-seconds.tsv") };
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

const xml = (name, options) => ({ [`app/build/test-results/test/TEST-${name}.xml`]: suite(name, options) });
const wire = (...rows) => ({ "app/build/reports/wire-contract/report.txt": rows.map((row) => row.join("\t")).join("\n") + "\n" });
const answer = (count) => ["answer", "GET", "/a", "200", String(count)];
const partOne = { ...xml("p.A", { tests: 3 }), ...wire(answer(2), ["field", "GET", "/a", "200", "/x", "1", "4"]) };
const partTwo = { ...xml("p.B", { tests: 2, skipped: 1 }), ...wire(answer(5), ["field", "GET", "/a", "200", "/x", "0", "3"], ["field", "GET", "/a", "200", "/y", "0", "1"]) };

test("allPartsGreen_everyClassOnce_passesWithTheTotalsAndOneWireReport", () => {
  const { status, output, wire: merged, seconds } = check({ "part-app-1": partOne, "part-app-2": partTwo, "part-checks": xml("m.C") }, { list: ["p.A", "p.B", "m.C"] });
  assert.equal(status, 0, output);
  assert.match(output, /3 classes, 6 tests, 1 skipped/);
  assert.equal(merged, "answer\tGET\t/a\t200\t7\nfield\tGET\t/a\t200\t/x\t1\t7\nfield\tGET\t/a\t200\t/y\t0\t1\n");
  assert.match(seconds, /^p\/A\t1\.5$/m);
});

test("aClassInNoPart_fails", () => {
  const { status, output } = check({ "part-app-1": partOne, "part-app-2": partTwo }, { list: ["p.A", "p.B", "p.New"] });
  assert.notEqual(status, 0);
  assert.match(output, /p\.New ran in no part/);
});

test("aClassInTwoParts_fails", () => {
  const { status, output } = check({ "part-app-1": partOne, "part-app-2": { ...partTwo, ...xml("p.A") } }, { list: ["p.A", "p.B"] });
  assert.notEqual(status, 0);
  assert.match(output, /p\.A ran in part-app-1, part-app-2/);
});

test("aClassTheUndividedRunDoesNotHold_fails", () => {
  const { status, output } = check({ "part-app-1": partOne, "part-app-2": partTwo }, { list: ["p.A"] });
  assert.notEqual(status, 0);
  assert.match(output, /p\.B ran .*not in the list/);
});

test("aClassThatRanFewerTestsThanItHolds_fails", () => {
  const { status, output } = check({ "part-app-1": partOne, "part-app-2": partTwo }, { list: ["p.A", "p.B"], listed: { "p.A": 4 } });
  assert.notEqual(status, 0);
  assert.match(output, /p\.A ran 3 tests and holds 4/);
});

test("anEmptyClassList_fails", () => {
  const { status, output } = check({}, { list: [] });
  assert.notEqual(status, 0);
  assert.match(output, /list of test classes is empty/);
});

for (const result of ["failure", "cancelled", "skipped", "", undefined]) {
  test(`aPartThatEnded_${result || "withoutAResult"}_fails`, () => {
    const { status, output } = check({ "part-app-1": partOne, "part-app-2": partTwo }, { list: ["p.A", "p.B"], needs: { ...GREEN, "app-tests": { result } } });
    assert.notEqual(status, 0);
    assert.match(output, /app-tests/);
  });
}

test("noNeedsAtAll_fails", () => {
  assert.notEqual(check({ "part-app-1": partOne }, { list: ["p.A"], needs: {} }).status, 0);
});

test("aFailedTest_isSaidTheWayGradleSaysIt", () => {
  const failure = `<failure message="java.lang.AssertionError: expected: &lt;1&gt; but was: &lt;2&gt;" type="java.lang.AssertionError">java.lang.AssertionError: expected: &lt;1&gt; but was: &lt;2&gt;\n\tat org.junit.X.fail(X.java:1)\n\tat p.A.works(A.java:12)\n</failure>`;
  const { status, output } = check({ "part-app-1": { ...xml("p.A", { failure, out: "<testcase name=\"fake()\"><failure message=\"x\">" }), "gradle.log": "> Task :app:test FAILED\n" } }, { list: ["p.A"], needs: { ...GREEN, "app-tests": { result: "failure" } } });
  assert.notEqual(status, 0);
  assert.match(output, /^A > works\(\) FAILED\n {4}java\.lang\.AssertionError: expected: <1> but was: <2>\n {4}.*A\.java:12/m);
  assert.doesNotMatch(output, /fake\(\)/);
});

test("aBuildThatFailedBeforeItsTests_showsTheLinesThatSayWhy", () => {
  const log = ["> Task :app:compileJava FAILED", "/x/Foo.java:3: error: cannot find symbol", ...Array(400).fill("noise"), "* What went wrong:", "Execution failed for task ':app:compileJava'.", "BUILD FAILED in 40s"].join("\n");
  const { status, output } = check({ "part-checks": { "gradle.log": log } }, { needs: { ...GREEN, checks: { result: "failure" } } });
  assert.notEqual(status, 0);
  assert.match(output, /Foo\.java:3: error: cannot find symbol/);
  assert.match(output, /\* What went wrong:\nExecution failed for task ':app:compileJava'/);
});

test("aFailedTestInAPartThatCallsItselfGreen_fails", () => {
  const failure = `<failure message="boom" type="java.lang.AssertionError">boom</failure>`;
  const { status, output } = check({ "part-app-1": { ...partOne, ...xml("p.A", { tests: 3, failure }) }, "part-app-2": partTwo }, { list: ["p.A", "p.B"] });
  assert.notEqual(status, 0);
  assert.match(output, /p\.A holds 1 failed test/);
  assert.match(output, /^A > works\(\) FAILED\n {4}boom$/m);
});

test("aReportWithoutItsCounts_fails", () => {
  for (const report of ["", "<testsuite name=\"p.A\">", suite("p.A").replace(' tests="1"', "")]) {
    const { status, output } = check({ "part-app-1": { ...partOne, "app/build/test-results/test/TEST-p.A.xml": report }, "part-app-2": partTwo }, { list: ["p.A", "p.B"] });
    assert.notEqual(status, 0, report);
    assert.match(output, /TEST-p\.A\.xml is not a complete test report/);
  }
});

test("theTextOfAPart_givesTheRunnerNoCommand", () => {
  const log = ["::error file=api/openapi.json::api/openapi.json is stale", "::stop-commands::x", "* What went wrong:", "a ##[group]b", "::add-mask::e", "::warning title=a:b::c", "\u0085::add-mask::f"].join("\n");
  const failure = `<failure message="::add-mask::a" type="E">x</failure>`;
  const { output } = check({ "part-checks": { "gradle.log": log, ...xml("m.C", { failure }) } }, { needs: { ...GREEN, checks: { result: "failure" } } });
  assert.match(output, /^error: api\/openapi\.json is stale$/m);
  assert.deepEqual(output.split("\n").filter((line) => /^[\s\u0085]*::|##\[/.test(line)), ["::error::checks ended with: failure. Its output says why above, else open the log of that job"]);
});

test("aPartWithoutAWordOnWhy_showsTheEndOfItsOutput", () => {
  const log = [...Array.from({ length: 100 }, (_, i) => `line ${i}`), "OwnerLeadApiPostgresTest > hangs() STARTED"].join("\n");
  const { status, output } = check({ "part-app-1": { "gradle.log": log }, "part-app-2": { ...partTwo, "gradle.log": "BUILD SUCCESSFUL in 7m\n" } }, { needs: { ...GREEN, "app-tests": { result: "cancelled" } } });
  assert.notEqual(status, 0);
  assert.match(output, /The end of the output of part-app-1:\nline 7\d\n[\s\S]*hangs\(\) STARTED/);
  assert.doesNotMatch(output, /line 60$|output of part-app-2/m);
  assert.match(output, /app-tests was cancelled .*a test that hangs/);
});

test("anAppPartWithoutAWireReport_fails", () => {
  const { status, output } = check({ "part-app-1": partOne, "part-app-2": xml("p.B") }, { list: ["p.A", "p.B"] });
  assert.notEqual(status, 0);
  assert.match(output, /part-app-2 .*wire-contract/);
});

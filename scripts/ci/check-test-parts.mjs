#!/usr/bin/env node
// The last step of the CI job `build` (SV-322; .github/workflows/ci.yml): the parts of the server build are one build
// again only when each of them succeeded and together they ran every test class once.
//
//   NEEDS='${{ toJSON(needs) }}' node scripts/ci/check-test-parts.mjs <parts> <out>
//
// <parts> holds one folder per artifact: `test-list`, the reports of `./gradlew test --test-dry-run` (what the undivided
// build would run), and `part-*`, each with the Gradle test reports, the output (gradle.log) and, for a part of
// :app:test, the wire-contract report. <out> receives the wire-contract report of all parts together (report.txt) and
// the measured time of each class of :app:test (test-seconds.tsv, see plan-test-part.mjs).
//
// Autoflow gives a writer the log of the job `build` and nothing else, so a red part is explained here, in the words
// Gradle uses.
import { appendFileSync, existsSync, mkdirSync, readFileSync, readdirSync, writeFileSync } from "node:fs";
import { basename, join } from "node:path";

const TEST_LIST = "test-list";
const APP_PART = "part-app-";
/** The Gradle output lines that say what failed, each shown with the lines that follow it. */
const SAYS_WHY = /^(?:e: |FAILURE:|\* What went wrong:|> Task \S+ FAILED|::error)|: error: |OutOfMemoryError|^##\[error\]/;
const LINES_AFTER = 6;
const LINES_SHOWN = 120;
/** The lines shown of a part that ended without saying why, for example at its time limit. */
const LINES_AT_THE_END = 30;

const [partsDir, outDir] = process.argv.slice(2);
if (!partsDir || !outDir) {
  console.error("usage: check-test-parts.mjs <folder of the parts> <folder for the merged reports>");
  process.exit(2);
}

const problems = [];
const summary = [];
const say = (line) => {
  console.log(line);
  summary.push(line);
};

const parts = foldersOf(partsDir).filter((name) => name !== TEST_LIST).map((name) => read(name));
checkResults(JSON.parse(process.env.NEEDS || "{}"));
if (problems.length === 0) {
  checkClasses();
}
writeSummary();
for (const problem of problems) console.log(`::error::${plain(problem)}`);
mergeReports();
process.exit(problems.length ? 1 : 0);

/** Anything but `success` is red: GitHub counts a skipped required job as passed, so nothing may pass by not running. */
function checkResults(needs) {
  if (Object.keys(needs).length === 0) problems.push("no part is known: the job must hand over its `needs`");
  for (const [job, { result } = {}] of Object.entries(needs)) {
    say(`- ${job}: ${result || "no result"}`);
    if (result === "success") continue;
    problems.push(result === "cancelled"
      ? `${job} was cancelled or ended at its time limit: the runner, or a test that hangs. No test is known to have failed; run the failed jobs again`
      : `${job} ended with: ${result || "no result"}. Its output says why above, else open the log of that job`);
  }
  if (problems.length) parts.forEach(explain);
}

/** Prints what failed in a part, or the end of its output when nothing in it says so and it did not end well. */
function explain({ name, suites, log }) {
  const failed = suites.flatMap((suite) => suite.failed);
  if (failed.length === 0 && !log.split("\n").some((line) => SAYS_WHY.test(line))) {
    const end = log.trimEnd().split(/\r?\n/).slice(-LINES_AT_THE_END);
    if (end.some((line) => line.startsWith("BUILD SUCCESSFUL"))) return;
    console.log(`\nThe end of the output of ${name}:\n${end.map(plain).join("\n")}`);
    return;
  }
  console.log(`\nWhat failed in ${name}:`);
  for (const { test, message, at } of failed) {
    console.log(`${plain(test)} FAILED`);
    for (const line of [...message.split("\n").slice(0, 12), ...(at ? [at] : [])]) console.log(`    ${plain(line)}`);
  }
  const lines = log.split(/\r?\n/);
  const shown = new Set();
  lines.forEach((line, i) => {
    if (SAYS_WHY.test(line)) for (let j = i; j <= Math.min(i + LINES_AFTER, lines.length - 1); j += 1) shown.add(j);
  });
  for (const i of [...shown].slice(0, LINES_SHOWN)) console.log(plain(lines[i]));
}

/** Text of a part as text: a line of it must not reach the runner as a workflow command. */
function plain(line) {
  return line.replace(/[\r\n]+/g, " ").replace(/^[\s\u0085]*::([\w-]+)[^:]*::/, "$1: ").replace(/^([\s\u0085]*)::/, "$1: :").replaceAll("##[", "# #[");
}

/** What ran in all parts against what the undivided build holds, class by class. */
function checkClasses() {
  const byName = (suites) => suites.reduce((names, suite) => names.set(suite.name, [...(names.get(suite.name) ?? []), suite]), new Map());
  const total = (suites, key) => suites.reduce((sum, suite) => sum + suite[key], 0);
  const expected = byName(read(TEST_LIST).suites);
  if (expected.size === 0) problems.push(`the list of test classes is empty: the artifact ${TEST_LIST} holds no report`);
  const ran = byName(parts.flatMap((part) => part.suites.map((suite) => ({ ...suite, part: part.name }))));
  for (const [name, listed] of expected) {
    const reports = ran.get(name) ?? [];
    const where = reports.map(({ part }) => part).join(", ");
    if (reports.length < listed.length) problems.push(`${name} ran in ${where ? `only ${where}` : "no part"}`);
    else if (reports.length > listed.length) problems.push(`${name} ran in ${where}: one part may run it (a @Nested class of a shared base class is reported by each subclass)`);
    // More is right: the list counts a parameterized test once, the run counts each of its cases
    else if (total(reports, "tests") < total(listed, "tests")) problems.push(`${name} ran ${total(reports, "tests")} tests and holds ${total(listed, "tests")}`);
  }
  for (const [name, reports] of ran) if (!expected.has(name)) problems.push(`${name} ran in ${reports.map(({ part }) => part).join(", ")} and is not in the list of the undivided build`);
  // Also when the job of the part says success: after a re-run of one part, another may still hold its first result
  for (const { name, suites } of parts) {
    for (const suite of suites) if (suite.failures > 0) problems.push(`${suite.name} holds ${suite.failures} failed test${suite.failures > 1 ? "s" : ""} in ${name}`);
    if (suites.some((suite) => suite.failures > 0)) explain({ name, suites, log: "" });
  }
  for (const { name, wire } of parts) if (name.startsWith(APP_PART) && wire.length === 0) problems.push(`${name} left no wire-contract report`);

  const row = (name, suites) => `| ${name} | ${suites.length} | ${total(suites, "tests")} | ${total(suites, "skipped")} | ${Math.round(total(suites, "seconds"))} |`;
  const all = parts.flatMap(({ suites }) => suites);
  say(`\nAll parts: ${all.length} classes, ${total(all, "tests")} tests, ${total(all, "skipped")} skipped (the undivided build holds ${expected.size} classes)\n`);
  say("| part | classes | tests | skipped | seconds in tests |\n|---|---|---|---|---|");
  for (const { name, suites } of parts) say(row(name, suites));
}

/** One wire-contract report for the whole build: the same rows as from one test JVM, their counts added up. */
function mergeReports() {
  const rows = new Map();
  for (const line of parts.flatMap(({ wire }) => wire)) {
    const cells = line.split("\t");
    // answer and fault rows end with one count, a field row with two (nulls, values): WireLedger.writeReport
    const counts = cells.splice(cells[0] === "field" ? -2 : -1).map(Number);
    const key = cells.join("\t");
    rows.set(key, (rows.get(key) ?? counts.map(() => 0)).map((count, i) => count + counts[i]));
  }
  mkdirSync(outDir, { recursive: true });
  const kinds = ["answer", "field", "fault"];
  const order = (key) => kinds.indexOf(key.split("\t")[0]);
  const keys = [...rows.keys()].sort((a, b) => order(a) - order(b) || (a < b ? -1 : 1));
  if (keys.length) writeFileSync(join(outDir, "report.txt"), keys.map((key) => `${key}\t${rows.get(key).join("\t")}\n`).join(""));

  const seconds = new Map();
  for (const { name, seconds: time } of parts.filter((part) => part.name.startsWith(APP_PART)).flatMap(({ suites }) => suites)) {
    const path = name.split("$")[0].replaceAll(".", "/");
    seconds.set(path, (seconds.get(path) ?? 0) + time);
  }
  const measured = [...seconds].sort(([a], [b]) => (a < b ? -1 : 1)).map(([path, time]) => `${path}\t${time.toFixed(1)}\n`);
  if (measured.length) writeFileSync(join(outDir, "test-seconds.tsv"), `# class of :app:test, seconds in CI (plan-test-part.mjs)\n${measured.join("")}`);
}

function writeSummary() {
  if (process.env.GITHUB_STEP_SUMMARY) appendFileSync(process.env.GITHUB_STEP_SUMMARY, `${[...summary, ...problems.map((problem) => `- **${problem}**`)].join("\n")}\n`);
}

function read(name) {
  const files = filesOf(join(partsDir, name));
  const textOf = (file) => readFileSync(file, "utf8");
  const wire = files.find((file) => basename(file) === "report.txt");
  const log = files.find((file) => basename(file) === "gradle.log");
  return {
    name,
    suites: files.filter((file) => /^TEST-.*\.xml$/.test(basename(file))).flatMap((file) => {
      const suite = suiteOf(textOf(file));
      if (suite) return [suite];
      problems.push(`${basename(file)} is not a complete test report (${name})`);
      return [];
    }),
    wire: wire ? textOf(wire).split(/\r?\n/).filter(Boolean) : [],
    log: log ? textOf(log) : "",
  };
}

/** One Gradle test report, or null when it is cut off. The output a test printed is dropped first: it may hold anything, XML too. */
function suiteOf(xml) {
  const body = xml.replace(/<!\[CDATA\[[\s\S]*?\]\]>/g, "");
  const attributes = (tag) => Object.fromEntries([...tag.matchAll(/([\w-]+)="([^"]*)"/g)].map(([, key, value]) => [key, unescape(value)]));
  const suite = attributes(/<testsuite\s[^>]*>/.exec(body)?.[0] ?? "");
  const [tests, skipped, failures, errors, seconds] = ["tests", "skipped", "failures", "errors", "time"].map((key) => Number.parseFloat(suite[key]));
  if (!suite.name || !body.includes("</testsuite>") || ![tests, skipped, failures, errors, seconds].every(Number.isFinite)) return null;
  const failed = [...body.matchAll(/<testcase\s([^>]*[^/>])>([\s\S]*?)<\/testcase>/g)].flatMap(([, head, content]) => {
    const failure = /<failure\s([^>]*)>([\s\S]*?)<\/failure>/.exec(content);
    if (!failure) return [];
    const { name, classname } = attributes(head);
    const at = unescape(failure[2]).split("\n").map((line) => line.trim()).find((line) => line.startsWith("at ") && line.includes(`${classname.split("$")[0].split(".").pop()}.java`));
    return [{ test: `${classname.split(".").pop()} > ${name}`, message: attributes(failure[1]).message ?? "", at }];
  });
  return { name: suite.name, tests, skipped, seconds, failures: failures + errors, failed };
}

function unescape(text) {
  return text.replace(/&(?:lt|gt|quot|apos|amp|#(\d+)|#x([\da-f]+));/gi, (entity, dec, hex) =>
    dec || hex ? String.fromCodePoint(dec ? Number(dec) : parseInt(hex, 16)) : { "&lt;": "<", "&gt;": ">", "&quot;": '"', "&apos;": "'", "&amp;": "&" }[entity]);
}

function foldersOf(dir) {
  return existsSync(dir) ? readdirSync(dir, { withFileTypes: true }).filter((entry) => entry.isDirectory()).map(({ name }) => name).sort() : [];
}

function filesOf(dir) {
  return existsSync(dir) ? readdirSync(dir, { recursive: true, withFileTypes: true }).filter((entry) => entry.isFile()).map((entry) => join(entry.parentPath, entry.name)) : [];
}

#!/usr/bin/env node
// Which test classes of :app:test one CI part runs (SV-322; .github/workflows/ci.yml, job app-tests).
//
//   node scripts/ci/plan-test-part.mjs 2/5 > build/part.txt
//   ./gradlew :app:test -PtestPart=build/part.txt
//
// Every part works out the same division from the sources, so nothing has to be kept by hand: a new test class is
// divided with the rest. Part 1 leaves out what the others take, so it also runs a class this script did not see. That
// the parts together ran every class once is checked afterwards, by check-test-parts.mjs, and not assumed here.
//
// Two things only make the division a good one, and a wrong guess in them costs time, never a test:
// - seconds: scripts/ci/test-seconds.tsv, measured by CI; a class without a row counts as a usual one of its kind.
//   When the parts drift apart, take the file from the artifact test-seconds of a green run of main: download it to an
//   empty folder and copy the one file.
// - context: classes with the same Spring configuration share one started context inside a part, so they stay together
//   unless they are too many for one part.
import { existsSync, readFileSync, readdirSync } from "node:fs";
import { dirname, join, relative, sep } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

const REPO = join(dirname(fileURLToPath(import.meta.url)), "..", "..");
const SOURCES = join(REPO, "app", "src", "test", "java");
const SECONDS = join(REPO, "scripts", "ci", "test-seconds.tsv");

/** The seconds of a class nobody measured yet: with a Spring context, and without one. */
const USUAL_WITH_SPRING = 8;
const USUAL = 1;
/** One Spring context keeps at most this share of a part together; a larger group is divided. */
const LARGEST_GROUP = 0.5;

const byName = (a, b) => (a < b ? -1 : a > b ? 1 : 0);
const sum = (sources) => sources.reduce((total, { seconds }) => total + seconds, 0);

/** The test sources of :app as {path: "vn/sunvibe/FooTest", context, seconds}. */
export function readSources() {
  const texts = new Map();
  for (const entry of readdirSync(SOURCES, { recursive: true, withFileTypes: true })) {
    if (!entry.isFile() || !entry.name.endsWith(".java")) continue;
    const file = join(entry.parentPath, entry.name);
    texts.set(relative(SOURCES, file).split(sep).join("/").slice(0, -".java".length), readFileSync(file, "utf8"));
  }
  const rows = existsSync(SECONDS) ? readFileSync(SECONDS, "utf8").split(/\r?\n/).filter((line) => line && !line.startsWith("#")) : [];
  return describe(texts, new Map(rows.map((row) => row.split("\t")).map(([path, seconds]) => [path, Number(seconds)])));
}

/** `texts` and `measured` by path; a context is told by the annotations of the class and of its base classes. */
export function describe(texts, measured) {
  const byClass = new Map();
  for (const path of [...texts.keys()].sort(byName)) byClass.set(path.split("/").pop(), path);
  const heads = new Map();
  const headOf = (path) => {
    if (!heads.has(path)) heads.set(path, head(path, texts.get(path), (name) => (byClass.has(name) && byClass.get(name) !== path ? headOf(byClass.get(name)) : null)));
    return heads.get(path);
  };
  return [...texts.keys()].sort(byName).map((path) => {
    const { annotations, tests, own } = headOf(path);
    const spring = annotations.includes("@SpringBootTest");
    const usual = tests ? (spring ? USUAL_WITH_SPRING : USUAL) : 0;
    return { path, context: spring && !own ? annotations : path, seconds: measured.get(path) ?? usual };
  });
}

function head(path, text, baseHead) {
  const code = text.replace(/\/\*[\s\S]*?\*\//g, "").replace(/^\s*\/\/.*$/gm, "");
  const declared = new RegExp(`^(?:(?:public|abstract|final)\\s+)*(?:class|interface|record|enum)\\s+${path.split("/").pop()}\\b[^{]*`, "m").exec(code);
  const before = declared ? code.slice(0, declared.index) : "";
  const base = baseHead(/\bextends\s+(\w+)/.exec(declared?.[0] ?? "")?.[1]);
  const annotations = before.slice(before.lastIndexOf(";") + 1)
    .replace(/@(?:TestInstance|Tag|ExtendWith|DirtiesContext|TestMethodOrder)\b(?:\([^()]*\))?/g, "").replace(/\s+/g, "");
  return {
    annotations: annotations + (base?.annotations ?? ""),
    tests: /@(?:Test|ParameterizedTest|RepeatedTest|TestFactory|TestTemplate)\b/.test(code) || (base?.tests ?? false),
    // A nested configuration or a dynamic property belongs to this class alone
    own: /@(?:TestConfiguration|DynamicPropertySource)\b/.test(code) || (base?.own ?? false),
  };
}

/** Divides `sources` into `parts` lists of nearly equal seconds; the same sources always give the same lists. */
export function split(sources, parts) {
  const share = sum(sources) / parts;
  const contexts = new Map();
  for (const source of [...sources].sort((a, b) => byName(a.path, b.path))) contexts.set(source.context, [...(contexts.get(source.context) ?? []), source]);
  const groups = [...contexts.values()].flatMap((group) => level(group.map((source) => [source]), Math.max(1, Math.ceil(sum(group) / (share * LARGEST_GROUP)))));
  const lists = level(groups, parts);
  if (lists.some((list) => list.length === 0)) throw new Error(`${parts} parts leave a part with no test class (${sources.length} sources)`);
  return lists;
}

/** The heaviest group first, each to the list that is lightest so far. */
function level(groups, count) {
  const lists = Array.from({ length: count }, () => []);
  const ordered = groups.filter((group) => group.length).sort((a, b) => sum(b) - sum(a) || byName(a[0].path, b[0].path));
  for (const group of ordered) lists.reduce((best, list) => (sum(list) < sum(best) || (sum(list) === sum(best) && list.length < best.length) ? list : best)).push(...group);
  return lists;
}

/** The lines app/build.gradle.kts reads: part 1 excludes the classes of the others, every other part includes its own. */
export function patternsOf(lists, part) {
  const lines = (verb, sources) => sources.flatMap(({ path }) => [`${verb} ${path}.class`, `${verb} ${path}$*.class`]);
  return part === 1 ? lines("exclude", lists.slice(1).flat()) : lines("include", lists[part - 1]);
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const [, part, parts] = /^(\d+)\/(\d+)$/.exec(process.argv[2] ?? "")?.map(Number) ?? [];
  if (!(part >= 1 && part <= parts)) {
    console.error("usage: plan-test-part.mjs <part>/<parts>, for example 2/5");
    process.exit(2);
  }
  const lists = split(readSources(), parts);
  console.error(`part ${part} of ${parts}: ${lists[part - 1].length} of ${lists.flat().length} sources, about ${Math.round(sum(lists[part - 1]))} of ${Math.round(sum(lists.flat()))} seconds`);
  process.stdout.write(patternsOf(lists, part).map((line) => `${line}\n`).join(""));
}

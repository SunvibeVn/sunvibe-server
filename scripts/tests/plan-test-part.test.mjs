// The division of :app:test into the parts CI runs side by side (SV-322): every class in one part, a class nobody
// listed included, and classes of one Spring context together where the balance allows it.
import { test } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { join } from "node:path";
import { describe, patternsOf, readSources, split } from "../ci/plan-test-part.mjs";
import { REPO_DIR } from "./helpers.mjs";

const source = (path, seconds = 1, context = path) => ({ path, seconds, context });
const total = (part) => part.reduce((sum, { seconds }) => sum + seconds, 0);

test("split_anySources_putsEachInExactlyOnePart", () => {
  const sources = Array.from({ length: 97 }, (_, i) => source(`p/C${i}`, (i * 7) % 13, `k${i % 9}`));
  const parts = split(sources, 5);
  assert.equal(parts.length, 5);
  assert.deepEqual(parts.flat().map(({ path }) => path).sort(), sources.map(({ path }) => path).sort());
});

test("split_theSameSourcesInAnotherOrder_givesTheSameParts", () => {
  const sources = Array.from({ length: 40 }, (_, i) => source(`p/C${i}`, i % 5, `k${i % 4}`));
  assert.deepEqual(split([...sources].reverse(), 4), split(sources, 4));
});

test("split_classesOfOneContextThatFit_stayTogether", () => {
  const sources = ["a", "b", "c", "d"].flatMap((key) => [1, 2, 3].map((i) => source(`${key}/C${i}`, 2, key)));
  for (const part of split(sources, 4)) assert.equal(new Set(part.map(({ context }) => context)).size, 1);
});

test("split_oneContextLargerThanAPart_isDividedInsteadOfFillingOnePart", () => {
  const parts = split(Array.from({ length: 100 }, (_, i) => source(`p/C${i}`, 10, "shared")), 5);
  for (const part of parts) assert.ok(total(part) >= 180 && total(part) <= 220, `${total(part)} seconds`);
});

test("split_morePartsThanSources_isRefused", () => {
  assert.throws(() => split([source("p/A")], 2), /no test class/);
});

test("patternsOf_partOne_leavesOutTheOthersAndSoTakesAClassNobodyListed", () => {
  const parts = [[source("p/A")], [source("p/B")], [source("p/C")]];
  assert.deepEqual(patternsOf(parts, 1), ["exclude p/B.class", "exclude p/B$*.class", "exclude p/C.class", "exclude p/C$*.class"]);
  assert.deepEqual(patternsOf(parts, 2), ["include p/B.class", "include p/B$*.class"]);
});

test("patternsOf_theOnlyPart_leavesNothingOut", () => {
  assert.deepEqual(patternsOf([[source("p/A")]], 1), []);
});

test("describe_twoClassesOfOneName_doNotDependOnTheOrderOfTheFiles", () => {
  const texts = [["a/Base", "@SpringBootTest\nclass Base {}"], ["b/Base", "class Base {}"], ["p/One", "class One extends Base {}"]];
  assert.deepEqual(describe(new Map(texts), new Map()), describe(new Map([...texts].reverse()), new Map()));
});

test("describe_aClassOfASharedBase_hasTheContextOfItsBase", () => {
  const texts = new Map([
    ["p/Base", "package p;\n@SpringBootTest(properties = {\"a=1\",\n\t\t\"b=2\"})\n@Import(X.class)\nabstract class Base {\n}\n"],
    ["p/One", "package p;\nclass One extends Base {\n\t@Test\n\tvoid a() {}\n}\n"],
    ["p/Two", "package p;\n/** A comment on class Two extends Other. */\n@TestInstance(TestInstance.Lifecycle.PER_CLASS)\nclass Two extends Base {\n\t@Test\n\tvoid a() {}\n}\n"],
    ["p/Own", "package p;\n@SpringBootTest(properties = \"a=1\")\nclass Own {\n\t@Test\n\tvoid a() {}\n}\n"],
    ["p/Plain", "package p;\nclass Plain {\n\t@Test\n\tvoid a() {}\n}\n"],
    ["p/Helper", "package p;\nfinal class Helper {\n}\n"],
  ]);
  const of = Object.fromEntries(describe(texts, new Map([["p/One", 40]])).map((entry) => [entry.path, entry]));
  assert.equal(of["p/One"].context, of["p/Two"].context);
  assert.notEqual(of["p/One"].context, of["p/Own"].context);
  assert.notEqual(of["p/Plain"].context, of["p/Own"].context);
  assert.equal(of["p/One"].seconds, 40);
  assert.ok(of["p/Two"].seconds > 0, "a class without a recorded time still counts");
  assert.equal(of["p/Helper"].seconds, 0);
});

test("theRepository_everyTestSourceIsPlannedAndThePartsAreEven", () => {
  const sources = readSources();
  assert.ok(sources.length > 300, `${sources.length} files`);
  for (const parts of [4, 5, 6]) {
    const planned = split(sources, parts);
    assert.equal(planned.flat().length, sources.length);
    const seconds = planned.map(total);
    assert.ok(Math.max(...seconds) <= 1.15 * Math.min(...seconds), `${parts} parts: ${seconds.map(Math.round).join(", ")}`);
  }
});

test("theCommand_printsThePatternsOfAPartAndRefusesAWrongOne", () => {
  const run = (...args) => spawnSync(process.execPath, [join(REPO_DIR, "scripts", "ci", "plan-test-part.mjs"), ...args], { encoding: "utf8" });
  const second = run("2/5");
  assert.equal(second.status, 0, second.stderr);
  assert.match(second.stdout, /^include vn\/sunvibe\/\S+\.class$/m);
  assert.doesNotMatch(second.stdout, /^exclude/m);
  assert.equal(run("1/1").stdout, "", "one part leaves nothing out, not even an empty line");
  for (const wrong of [[], ["6/5"], ["0/5"], ["x"]]) assert.notEqual(run(...wrong).status, 0, `accepted ${wrong}`);
});

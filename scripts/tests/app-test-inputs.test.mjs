// Some tests of :app read files outside the source folders: compose files, runbook SQL, a corpus of another module.
// Gradle sees only what the task declares, so without an entry an edit of such a file leaves a local :app:test
// UP-TO-DATE and the test that pins the file does not run (SV-395).
import { test } from "node:test";
import assert from "node:assert/strict";
import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { REPO_DIR } from "./helpers.mjs";

const read = (path) => readFileSync(path, "utf8").replace(/\r\n/g, "\n");
const literals = (text) => [...text.matchAll(/"([^"]*)"/g)].map(([, literal]) => literal);

const TESTS = join(REPO_DIR, "app", "src", "test", "java");
const sources = readdirSync(TESTS, { recursive: true }).filter((name) => name.endsWith(".java"))
  .map((name) => read(join(TESTS, name)));

// How the tests leave the app folder: Path.of("..", "docker", ...), "../api/openapi.json", and from user.dir
// resolveSibling("docker")
const paths = new Set(sources.flatMap((source) => [
  ...[...source.matchAll(/Path\.of\(\s*"\.\."((?:\s*,\s*"[^"]*")+)/g)].map(([, rest]) => literals(rest).join("/")),
  ...[...source.matchAll(/"\.\.\/([^"]+)"/g)].map(([, path]) => path),
  ...[...source.matchAll(/getProperty\("user\.dir"\)\)\s*\.resolveSibling\(("[^"]*")\)((?:\s*\.resolve\("[^"]*"\))*)/g)]
    .map(([, first, rest]) => literals(first + rest).join("/")),
]));

const task = /^tasks\.named<Test>\("test"\) \{\n([\s\S]*?)^\}/m.exec(read(join(REPO_DIR, "app", "build.gradle.kts")))?.[1];
const declared = [...(task ?? "").matchAll(/^ +(?:inputs\.files?\()?rootProject\.(?:file|fileTree)\("([^"]+)"\)/gm)]
  .map(([, path]) => path);

test("the paths and the declared inputs are found", () => {
  assert.ok(paths.has("docker/clamav/compose.yaml"), [...paths].join(", "));
  assert.ok(paths.has("docker/media-processor"), [...paths].join(", "));
  assert.ok(paths.has("api/openapi.json"), [...paths].join(", "));
  assert.ok(declared.includes("api/openapi.json"), declared.join(", "));
});

test("every file outside the source folders that a test of :app reads is an input of :app:test", () => {
  const missing = [...paths].filter((path) => !declared.some((input) => path === input || path.startsWith(`${input}/`)));
  assert.deepEqual(missing.sort(), []);
});

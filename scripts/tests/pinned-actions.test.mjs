// A tag of an action can be moved to other code, and a workflow that reads secrets would run it (SV-107). Every action is
// therefore pinned to a commit, with its version beside it.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { REPO_DIR } from "./helpers.mjs";

const FOLDER = join(REPO_DIR, ".github", "workflows");

for (const name of readdirSync(FOLDER).filter((file) => /\.ya?ml$/.test(file))) {
  test(`${name}: every action is pinned to a commit`, () => {
    const text = readFileSync(join(FOLDER, name), "utf8").replace(/\r\n/g, "\n");
    const unpinned = [...text.matchAll(/^[ \t-]*uses:[ \t]*(.+)$/gm)].map(([, action]) => action)
      .filter((action) => !action.startsWith("./") && !/@[0-9a-f]{40} # v\d/.test(action));
    assert.deepEqual(unpinned, []);
  });
}

// Every commit of main keeps a finished run (SV-107 INF-10): a workflow that runs on a push cancels only the runs of a
// pull request. With one group per branch, two merges close together would cancel the first one's build.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { REPO_DIR } from "./helpers.mjs";

const FOLDER = join(REPO_DIR, ".github", "workflows");
const PULL_REQUEST = "github.event_name == 'pull_request'";

const pushWorkflows = readdirSync(FOLDER)
  .filter((name) => /\.ya?ml$/.test(name))
  .map((name) => ({ name, text: readFileSync(join(FOLDER, name), "utf8").replace(/\r\n/g, "\n") }))
  .filter(({ text }) => /^ {2}push:/m.test(text));

test("the workflows that run on a push are found", () => {
  assert.deepEqual(pushWorkflows.map(({ name }) => name).filter((name) => name === "ci.yml"), ["ci.yml"]);
});

for (const { name, text } of pushWorkflows) {
  test(`${name}: a push run has a group of its own and is never cancelled by a later push`, () => {
    const block = /^concurrency:\n((?:[ \t]+.*\n|\n)+)/m.exec(text);
    if (!/^concurrency:/m.test(text)) return; // no group: GitHub cancels nothing
    assert.ok(block, "concurrency is written as a block with group and cancel-in-progress");
    const setting = (key) => new RegExp(`^ {2}${key}: (.+)$`, "m").exec(block[1])?.[1].trim();
    assert.ok(setting("group")?.endsWith(`\${{ ${PULL_REQUEST} && github.ref || github.run_id }}`), setting("group"));
    assert.equal(setting("cancel-in-progress"), `\${{ ${PULL_REQUEST} }}`);
  });
}

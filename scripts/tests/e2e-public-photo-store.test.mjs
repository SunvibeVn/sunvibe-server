// Where photo publication is turned on (listing-publish E06-S14 spec 5.10, 8; E06S14-D17): in the two run scripts of the
// media E2E run, with a local public store in a folder of its own, and in no other script or profile of this repository.
// The scripts are read as text; e2e-runners-sh.test.mjs and e2e-runners-ps1.test.mjs run them.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { REPO_DIR } from "./helpers.mjs";

const DEV = join(REPO_DIR, "scripts", "dev");
const PROFILES = join(REPO_DIR, "app", "src", "main", "resources");
const ADDRESS = "http://localhost:8091";
const read = (path) => readFileSync(path, "utf8").replace(/\r\n/g, "\n");

const RUN_SCRIPTS = {
  "run-e2e-media-api.sh": {
    folder: "$root/listing-public",
    made: /^mkdir -p .*"\$root\/listing-public"/m,
    printed: /^echo ".*http:\/\/localhost:8091.*"$/m,
  },
  "run-e2e-media-api.ps1": {
    folder: "$listingPublic",
    made: /^\$listingPublic = Join-Path \$root 'listing-public'\nNew-Item -ItemType Directory -Path .*\$listingPublic\b/m,
    printed: /^ *Write-Host ["'].*http:\/\/localhost:8091.*["']$/m,
  },
};

/** The settings of the public store as the script passes them to the API, in their order. */
const publicMediaArguments = (text) =>
  [...text.matchAll(/--app\.listing\.public-media\.([a-z.-]+=[^"'\s\\]+)/g)].map(([, setting]) => setting);

test("bothRunScripts_localStore_publicationOn", () => {
  for (const [name, { folder, made, printed }] of Object.entries(RUN_SCRIPTS)) {
    const text = read(join(DEV, name));

    assert.deepEqual(publicMediaArguments(text),
      ["publication-enabled=true", "store=local", `local.root=${folder}`, `base-url=${ADDRESS}`], name);
    assert.match(text, made, `${name} makes the folder of the public store`);
    assert.match(text, printed, `${name} prints the address of the images`);
    assert.ok(text.slice(0, text.search(/^[^#]/m)).includes(ADDRESS), `the comment at the top of ${name} names the address`);
  }
});

test("otherScriptsAndProfiles_publication_notTurnedOn", () => {
  const files = [
    ...readdirSync(DEV).filter((name) => !(name in RUN_SCRIPTS)).map((name) => join(DEV, name)),
    ...readdirSync(PROFILES).filter((name) => /^application.*\.yml$/.test(name)).map((name) => join(PROFILES, name)),
  ];
  // the property in its two forms and the variable; a comment that names it turns nothing on and counts all the same
  const lines = files.flatMap((file) => read(file).split("\n").filter((line) => /publication[-_]?enabled/i.test(line))
    .map((line) => line.trim()));

  assert.ok(files.length >= 10, `${files.length} files were read`);
  assert.deepEqual(lines, ["publication-enabled: ${LISTING_PUBLIC_MEDIA_PUBLICATION_ENABLED:false}"]);
});

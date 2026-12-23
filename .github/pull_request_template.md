## What and why
Feature / fix:
Brief / spec / plan: sunvibe-hub/docs/features/<module>/<feature>/ (brief/, impl/specs/, impl/plans/)
Related PR (other repo):

## Checklist
- [ ] ./gradlew build passes locally (Docker running for the PostgreSQL tests)
- [ ] API changed: api/openapi.json regenerated and committed; a second exportOpenApi leaves it unchanged
- [ ] Flyway: only new migrations, read line by line by the owner; check-migration-history passes
- [ ] Independent review (hub docs/setup/checklists/be-review.md) without open Blocker/Major; security-reviewer /
      migration-specialist by the triggers in hub docs/setup/AI_FLOW.md section 8
- [ ] /api-handoff written when the FE is affected (BE commit and contract sha256 pinned)
- [ ] /update-docs run and hub docs PR opened

## Gate
<!-- Fill before the merge into main. -->
Gate: 2 (backend PR) | none, because:
By: owner, YYYY-MM-DD: "<the owner's words>" | Claude under <DEL-n or dated owner decision>, YYYY-MM-DD | not passed yet
Head approved (full SHA):

## Review
<!-- Fields: hub docs/setup/AI_FLOW.md section 8. An AI review is not the gate. In a public repository, name an unfixed
     security finding only in the hub. -->
Reviews (each reviewer, date, head SHA it read):
Not to be reported, as told to the reviewers (or "none"):
Findings per severity; each Blocker and Major in one line with the commit that fixed it:
Listed by the reviewers as not checked:
Commits after the reviewed head ("none", or what they change and whether they were reviewed again):

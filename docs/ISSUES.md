# Issues as the agent work queue

Plan, December 2026. Phase 1 is built (not yet tried on a physical device); each later phase has a tracking issue.

GitHub issues are the one task format that every agent Varde delegates to already reads: `@claude` answers a mention on an
issue and Copilot's coding agent works from an issue assigned to it. A well-written, ordered set of issues is a to-do
list an agent can pick up without Varde in the loop. Varde's job is to make that list easy to write, order, dispatch and
close from a phone, and to connect it to the missions, validation and release readiness Varde already has.

## Decision: missions are backed by issues

Varde already has two partial versions of this. Missions (`WorkItem` with kind Task) hold an objective, acceptance
criteria, constraints, questions, delegations, validation and history, but only on the phone; agents see them only in a
brief. Issues can be read in the repository workspace and created from a work item, but not edited, labeled, filtered or
ordered.

A third, separate issue manager would break "one concept, one type" (CODE_RULES.md) and "do not reinvent an issue
tracker" (VISION.md). Instead, a mission can be linked to one issue, and the two split the work:

| Lives on GitHub (the issue) | Lives in Varde (the mission) |
|---|---|
| Title, objective, acceptance criteria as checkboxes, constraints, open questions | Product, priority and position in the queue |
| State, labels, assignees, milestone, comments | Decisions, validation results and their evidence |
| Linked pull requests | Dated history, delegation tracking IDs |

GitHub stays the source of truth for what the issue says. A mission without an issue keeps working exactly as today, and
an existing issue can be adopted into a mission. Issues that aren't missions are still listed and can be triaged; nothing
requires every issue to become a mission.

## The issue body

Varde writes a plain Markdown body that reads well to a person and an agent:

```markdown
## Objective
…

## Acceptance criteria
- [ ] …
- [ ] …

## Constraints
…

## Open questions
…
```

Repository instructions (AGENTS.md, CLAUDE.md) are not copied into the issue: agents read them from the repository, and
copying them would go stale. Offering a repository's own issue templates (`.github/ISSUE_TEMPLATE`) is left for
triage (phase 4): a template's fields don't map onto a mission's, and an agent works best from the fixed sections.

Reading back, Varde recognizes these headings (level 2 or 3, ignoring code blocks) and the checkboxes under acceptance
criteria. **Update issue…** replaces only those sections: other text, other headings and their content keep their place,
a section the issue lacked is added after Varde's last one, a field cleared in the mission removes its section, and
criteria ticked on GitHub stay ticked while their text is unchanged. An issue with none of the headings is reported as
such; linking it makes its whole body the mission's objective, and updating it adds the sections below the existing text.

GitHub has no conditional writes for issues, so the mission keeps a short key of the issue's title and body as Varde last
read or wrote them. Before writing, Varde reads the issue again (a saved offline copy is refused); if the key differs,
it shows the current text and labels the button **Replace on GitHub**. Comments don't change the key, unlike
`updated_at`. When the mission card loads its issue and the two agree, the key is refreshed. **Copy from issue…** goes the
other way and changes only the mission.

## The queue

Each product has a **Queue**: open issues in its repositories carrying a ready label (default `agent-ready`, chosen per
product), in an order you set by hand. The order is stored with the portfolio. Issues that gain the label elsewhere
appear at the end, oldest first, and say so. Nothing is scored or ranked automatically.

**Dispatch** uses the existing deliveries (assign to Copilot, mention `@claude`) with the issue's own text as the brief,
plus the tracking ID. Before dispatching, Varde shows the delegations still in flight in the same repository, so you can
decide whether a second agent working there at the same time is wise. It does not guess whether two issues overlap.

## Closing the loop

The existing chain (delegation → pull request → checks → merged → validated) gains the issue at both ends. When a
validation passes, Varde offers, with confirmation, to tick the acceptance criteria it covered and to close the issue
with a comment linking the merge. A failed validation offers to reopen it. Closing on GitHub without validation leaves the
mission waiting for validation, as today.

## Phases

1. **Issue-backed missions** ([#36](https://github.com/vardirhq/varde/issues/36)). Link a mission to a new or existing issue; write and read the body format; show state,
   labels, assignees and linked pull requests (timeline cross-references) on the mission. **Done:** create (prefilled with the sections), link
   by number or URL, add a mission from an issue, update, copy from the issue, and the issue named in handovers. The key
   is one optional field, so the portfolio stays version 4 and older Varde builds still read new backups (they drop the
   key, which only means the next update asks first). *Acceptance:* body round trip, partial and hand-edited bodies, the
   stale-edit check and storage are unit tested (`MissionIssueTest`). *Not yet tried on a physical device.*
2. **Queue and dispatch** ([#37](https://github.com/vardirhq/varde/issues/37)). The per-product queue, manual order, ready label, dispatch from the queue and the in-flight
   warning. *Acceptance:* ordering with unlisted and closed issues, label filtering across repositories, unit tested.
3. **Capture** ([#38](https://github.com/vardirhq/varde/issues/38)). Android share target: a shared link, text or screenshot opens a draft issue (or mission) for a chosen
   product. Images are never uploaded without confirmation; GitHub's API has no image upload, so screenshots stay local
   until shared by hand. *Acceptance:* intent parsing unit tested; tried from a browser and the screenshot share sheet.
4. **Triage** ([#39](https://github.com/vardirhq/varde/issues/39)). Edit title and body, labels, assignees, milestone, close and reopen, with filters by label, assignee,
   milestone and author across a product's repositories. All writes go through the confirmation dialogs.
5. **Validation closes issues** ([#40](https://github.com/vardirhq/varde/issues/40)). Ticking acceptance criteria and closing or reopening from validation results.
6. **Agents file follow-ups** ([#41](https://github.com/vardirhq/varde/issues/41)). A suggested AGENTS.md line asks agents to open follow-up work as issues with a
   `follow-up` label instead of TODO comments or notes files. The Inbox lists new ones under a section of their own for
   triage: queue, turn into a mission, or close.

## Not planned

GitHub Projects boards and custom fields (GraphQL only, and more than a queue needs), automatic dispatch without your
confirmation, automatic priority or effort estimates, and generated issue text used for status or ordering. On-device
assistance may draft an issue body, marked as generated and editable, like handover briefs today.

## Permissions

Creating and editing issues needs `public_repo` for public repositories and `repo` for private ones, which Varde
already requests when you choose write or private access at sign-in. A 403 or 404 on an issue write should explain the
missing scope, as Actions writes already do.

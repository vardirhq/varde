# Command center plan

Varde's direction: the operational layer above development, where a developer sees what needs them across the portfolio,
delegates, reviews, validates and releases from a phone. This file holds the audit of what existed, the phases, and their
status. **Done** means built and unit tested; anything not yet tried on a physical device says so.

## Audit (December 2026)

| Area | Already in Varde | Gaps found |
|---|---|---|
| 1. Attention center | Inbox: failing PR checks, failed default-branch workflows, review requests, reviews of your PRs, mentions, assigned work, delegations. Partial loads reported; dismissals with undo; background checks. | Items said *what* (a label), not *why*. The order was fixed and unexplained. No decisions or validation. Inactive projects not surfaced. |
| 2. Missions | Product work items (Task, Idea, Milestone) with title, details and a GitHub link, backed up with the portfolio. | No objective/criteria/constraints, no target repository, no history, no link to delegations. |
| 3. Delegation | Briefs with AGENTS.md/CLAUDE.md verbatim and screen evidence; tracking IDs; delivery to `@claude`, `@copilot`, Copilot assignment; tracked in the Inbox. | Delegations weren't tied to the work they served; follow-ups started from scratch; merged vs closed was forgotten once done. |
| 4. Decision inbox | None. | Everything. |
| 5. Validation | Install APKs from releases and workflow artifacts, per PR. | No place to record a test result, no link from result to a corrective assignment. |
| 6. Project intelligence | Product "This week" (merged, released, stuck) counted from GitHub. | Inactivity, documented goals and recent decisions not shown. |
| 7. Release readiness | Per repository: unreleased commits since the last release, default-branch checks. | Not configurable; manual validation, decisions and regressions not considered. |

## Phases

### Phase 1: attention that explains itself (done)
- Every GitHub item in the Inbox states why it is there, from the query that found it.
- "Why this order?" explains the fixed section order. Nothing is scored.
- A **Your records** section lists quiet focused or high-priority products, open decisions and missions waiting for
  validation, from local records and the repository list.

Acceptance: each `AttentionKind` has a reason (unit tested); local attention lists only open decisions and missions whose
merged delegation has no later validation (unit tested). *Not yet tried on a physical device.*

### Phase 2: persistent missions (done)
A product's **Task** is a mission: objective and rationale, target repository, acceptance criteria, constraints, open
questions, linked delegations and a dated history (notes, validation results, delegations, decisions). Stored with the
portfolio (format version 3; versions 1–2 still load) and included in portfolio backups, so missions move between
devices. **Share** exports a readable record of a mission or decision for people or other tools.

Acceptance: round trip, old-format loading, history cap, and rejection of unknown data are unit tested.

### Phase 3: missions connected to delegation (done)
- **Delegate…** on a mission opens the product handover with the mission's objective, criteria, constraints, questions and
  earlier work filled in, and its repository selected. Tracking links the delegation to the mission and records it.
- **Follow-up assignment…** carries the earlier delegations and results, so another agent or a person can continue.
- Delegations remember whether their pull request was merged or closed.
- Mission status comes from evidence: delegation stages, then recorded validation.

Acceptance: status for each delegation stage, re-validation after a follow-up merges, and the handover text are unit tested.

### Phase 4: human decision inbox (done, first version)
A **Decision** holds the question and context, the options with trade-offs, and once decided, the choice; the rationale
is kept in the history, and reopening keeps the earlier choice. Open decisions appear in the Inbox.

Planned: decisions raised from a pull request or agent report; linking a decision to the mission it blocks.

### Phase 5: validation workflow (done, except screenshots)
Done: **Record validation…** on a mission (passed or failed, with build and observations); a failure offers
**Delegate a fix…**, a corrective assignment that quotes the failure. Varde remembers the build last installed from
**Install a build** for each repository (artifact or release, version, branch, commit, workflow run) and starts the
validation note of a mission in that repository with it, so a result traces back to a commit. Cleared on sign-out.
Planned: attach screenshots (needs storage and sharing design); link a validation to a pull request directly.

Acceptance: build descriptions for artifacts and releases, and storage round trip, are unit tested.

### Phase 6: project intelligence (done, first version)
Each product shows a **Project record**: when its repositories were last pushed to (GitHub), missions in flight, to
validate and with failed validation, open decisions, and the three most recent decisions with their dates (your
records). Each fact is labeled with its source. A focused or high-priority product with no pushes for 30 days, and not
paused, appears in the Inbox as quiet. Nothing generated is shown here.

Acceptance: last push, the quiet rule (paused and unknown excluded), which products reach the Inbox, and the record
summary are unit tested. Planned: documented goals from the repository (ROADMAP, milestones) next to the product's own.

### Phase 7: release readiness (done, first version)
Under **Release readiness**, each product lists its **release requirements**, chosen per product with **Choose…**:
default-branch checks pass, no open pull request failing checks, changes since the last release (GitHub); merged missions
validated, no unresolved failed validation, no open decision (your records). Each shows Met, Blocking or Unknown with its
evidence; tapping one opens where it's fixed (the runs, the pull request, the releases page, or the mission or decision).
Missing data is Unknown, never Met. Stored with the product; requirement names from a newer Varde are skipped.

Acceptance: each requirement's states, scoping to the product's repositories, the verdict line and storage are unit
tested. Planned: release notes drafted as a requirement; a release action once every requirement is met.

### UI review (December 2026)
Screens rendered from sample data (docs/SCREENSHOTS.md) showed the product page had grown to about five screens with
the actions last. Now a product opens with **Needs you** (failed validation, agent pull requests failing or ready, merges
to validate, open decisions, most urgent first), then the plan, then missions and decisions; this week, release and the
project record follow as one-line summaries that open on tap. A mission or decision shows the one action that moves it
forward (for example **Delegate a fix…** after a failed validation), **Add note…**, and the rest in a menu with Delete
last. The Inbox banner is shorter and its header uses icons; product cards show failures in the failure color.

Acceptance: what reaches Needs you and its order, the leading action per state, and the record line are unit tested;
CI uploads the rendered screens with every run. *Not yet tried on a physical device.*

### Phase 8: real use
Run Varde's own development through missions and decisions; adjust from what gets in the way.

## Principles kept
Local storage only; no new backend or AI dependency. GitHub writes stay confirmed and go through the existing dialogs.
Generated text is never used for status or ordering.

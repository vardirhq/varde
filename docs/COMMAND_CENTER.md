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
- A **Decisions & validation** section lists open decisions and missions waiting for validation, from local records.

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

### Phase 5: validation workflow (started)
Done: **Record validation…** on a mission (passed or failed, with build and observations); a failure offers
**Delegate a fix…**, a corrective assignment that quotes the failure.
Planned: pre-fill the build (artifact, commit, PR) after an install from **Install a build**; attach screenshots;
remember which build is installed.

### Phase 6: project intelligence (planned)
Show inactive products (no merged work or releases in N weeks), the product's open decisions and recent decided ones, and
pending validation next to "This week". Label every fact as GitHub, your notes, or generated.

### Phase 7: release readiness (planned)
Per-product release requirements chosen from: checks passing, no missions waiting for validation, no open decisions, no
failed validation since the last release, release notes drafted. Show which requirement blocks and offer the action that
clears it.

### Phase 8: real use
Run Varde's own development through missions and decisions; adjust from what gets in the way.

## Principles kept
Local storage only; no new backend or AI dependency. GitHub writes stay confirmed and go through the existing dialogs.
Generated text is never used for status or ordering.

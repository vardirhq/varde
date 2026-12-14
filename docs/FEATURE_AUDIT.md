# Mobile development feature audit

December 2026. Baseline [db7ff44](https://github.com/vardirhq/varde/commit/db7ff44), including the first Open PRs tab.
This is a source and workflow review. Validate the interaction design on a phone.

The most expensive interruption is losing context between assigning work, waiting for CI, reviewing the result and
testing the build. Keep those steps connected. A developer should be able to tell which commit produced a result,
what is missing and what they can do next.

## First update — review, CI and visual verification

* **Inbox → Open PRs.** Search included repositories, then fetch details and check runs for the first ten results.
  Check another ten on demand. Filter by readiness, failing or running checks, conflicts and drafts. A draft can
  also fail. A clean, explicitly mergeable, open, non-draft PR with a complete set of fresh passing check runs
  can show Ready to merge. Inspect external statuses, required reviews and changes before confirming a merge.
  Search returns at most 100 PRs per eight repositories. Status filters only cover loaded evidence.
* **Inbox → CI.** See the latest 20 runs from each included repository across branches, active first, then most
  recently updated. Filter failures or completed runs. Open a run for existing job logs, reruns, cancellation,
  Pages links when detected, build installation and handover. Refresh manually. A run outside the window can
  still be watched. Watch a running job's parent run for a one-time completion alert through optional background
  checks (roughly 30 minutes, subject to Android scheduling). No extra background scan of all branches.
* **Run or PR → Builds and screenshots.** Browse image archives and step through PNG, JPEG and WebP files.
  Compare the same path side by side with an earlier artifact of the same name, favoring the default branch.
  Check the branch and commit before drawing conclusions. An earlier run may have failed or used different test data.
  The picker considers the latest 100 repository artifacts. PR builds match the head SHA. No synthetic before
  image when the file is missing. ZIP downloads are limited to 60 MB and individual images to 12 MB.
  Previews are downsampled and temporary. No artifact content is sent to an agent automatically.
* **Acceptance on a phone.** Watch a run, leave the app, return from its completion notification and check the
  repository and run ID. Try a failed draft, offline refresh, empty archive and missing comparison path. Verify that
  the original attention count is unchanged, talkback controls work and the existing confirmation dialogs remain.

## Follow-up work in priority order

| Area | Existing capability | Next useful increment and acceptance |
|---|---|---|
| Validation and releases | Manual observations, last installed build, configurable release requirements | Record merge SHA and date, verify the tested build contains the work and evaluate requirements independently of display labels. An earlier test or a missing delegation must never silently satisfy a requirement. |
| Installed builds | APK download and installation from Actions and releases | List installed vs available builds by package, selected branch and workflow. Detect incompatible signing, show changes, allow opt-in alerts and keep Android confirmation. |
| Acceptance checks | Missions already store criteria and follow-ups | Record pass, fail or skip per criterion, resume later, attach local screenshots and preview the failed steps before sharing a fix assignment. |
| Backup | Per-account product export | Versioned restore of linked delegations, exclusions, groups, pins and preferences. Test a clean-device round trip and older backups. Exclude tokens and response caches. |
| Search and navigation | Repository list and file browsing | Open pasted GitHub URLs, find local records and recent work, then add remote issue and code search, file history and blame as needed. Respect exclusions. |
| Activity | Weekly product summaries and actionable inbox | Show observed changes since last visit across projects. Separate activity from tasks, add snooze and saved filters. Explain missing intervals. |
| Review continuity | Diffs, line comments and PR actions | Track viewed files per revision, resume drafts, show changes since review and invalidate obsolete line positions. Add author/product filters and PR readiness alerts. |
| Delegation | Tracking IDs, PR stages, follow-up handovers | Show agent, last observed event, attempts and linked missions together. No inference that an agent is working from silence. |
| Android integration | Notifications and build installer | Receive shared links, images and notes into a mission draft. Offer optional widgets without exposing private titles by default. |
| Dependencies | Products group repositories | Start with explicit dependencies and pinned Cargo revisions. Show actual upstream changes and offer a reviewed update assignment. |
| Issue triage | Create, read and discuss issues | Add label, assignee and milestone filters before expanding issue editing. |
| Visual review | Image archives and comparison | Add swipe, zoom, image difference overlays, logs and test reports if useful. Capture the selected path and run in a handover with explicit sharing. |

Before adding more dashboards, share requests across screens, measure request volume and preserve cache age and
partial results. Keep a phone-sized navigation structure. Revisit a dedicated Builds destination when subscriptions
exist. Defer automatic merging, general project management, a terminal, a full IDE and any mandatory cloud service.

Reference workflows: [GitHub Mobile](https://docs.github.com/en/get-started/using-github/github-mobile),
[Graphite PR inbox](https://graphite.com/docs/customize-pr-inbox) and [GitHub CLI artifact downloads](https://cli.github.com/manual/gh_run_download).

## Update 2 — validation evidence

In a mission, choose **Record validation**. Confirm the last build installed from Varde only if you tested it,
or enter the full commit SHA of the revision you tested. Enter observations and choose pass or fail.
To correct a result, record a new test. Reopen completed missions with the checkbox to add a test.

* A merged mission needs a passing record dated strictly after every linked merge. The tested revision must
  equal or descend from every merge commit in the same repository. Varde uses GitHub's compare endpoint for
  distinct hashes and saves the result with the note. Commit history establishes ancestry only. It cannot
  prove the APK contents or that a change was not subsequently reverted.
* A missing link, unavailable merge metadata or unverified pass leaves release readiness unknown. A failed
  test continues to block the failure requirement until a qualifying pass. Completing a task never waives it.
  No checks, incomplete checks and cached check data cannot establish a passing default branch.
* Existing notes remain readable. Older tracked merges are refreshed up to five at a time and linked records
  are retained beyond the ordinary 50 finished assignments. A portfolio backup still needs matching delegation
  records to verify its links. Older clients cannot read portfolio version 4 or delegation version 2.
* On a phone, try a pre-merge build, the exact merge, a later build, an offline comparison and a manual result.
  After reopening the app, check history and the product release requirements, including a completed failed task.

# Code rules

These keep the app small enough to hold in your head. `python3 scripts/check_tidy.py` checks the mechanical ones and CI
runs it on every push and pull request; the rest are for review.

## Layout

Sources live under `app/src/main/java/no/vardir/varde/`, one package per area. A file's package always matches its folder.

| Package | Holds | May use |
|---|---|---|
| `github` | GitHub client, session, cached loading, URL and JSON helpers | nothing else in Varde |
| `ui` | Theme, shared components, status labels, markdown, loaders | `github` |
| `inbox` | Attention feed, inbox screen, dismissals | anything |
| `products` | Portfolio, product screens, missions and decisions | anything |
| `delegation` | Handovers, agent delivery, delegation tracking | anything |
| `repository` | Repository workspace pages, pull requests, runs, releases, files | anything |
| `builds` | Finding, downloading and installing APKs | anything |
| `assist` | Optional on-device assistance | anything |
| `settings` | Sign-in and settings screens | anything |
| root | `MainActivity`, navigation, `AppViewModel`, background checks and notifications | anything |

`github` and `ui` are the foundation: features build on them, never the reverse (checked). A new package is added to this
table and to `scripts/check_tidy.py` in the same change.

`MainActivity`, `InboxCheckWorker` and `InstallResultReceiver` stay in the root package: Android and WorkManager create
them by class name, so moving them breaks the manifest or work scheduled on installed phones (checked).

Tests mirror the package of the code they test.

## Size and tidiness (checked)

- A Kotlin file has at most 400 lines. Split by responsibility (the screen, its dialogs, its pure logic) rather than
  arbitrarily.
- App code lines have at most 160 characters. Tests may exceed this for verbatim GitHub JSON.
- No tabs or trailing whitespace.
- No unused imports. Names used only in comments or string text don't count; names in `${…}` templates do.

## Safety (checked)

- No `android.util.Log`, `println` or `printStackTrace`: logs can leak tokens or private repository data. Show errors in
  the UI instead.
- No `GlobalScope`: work must stop on sign-out.
- `GH_CLIENT_SECRET` never appears in the app.
- `TODO` and `FIXME` name an issue (`TODO(#42)`), so they don't rot.

## For review

- Pure logic (parsing, status, ordering, encoding) goes in plain functions with unit tests, separate from composables.
- One concept, one type. Extend an existing model (as missions extend `WorkItem`) before adding a parallel one.
- Stored formats carry a version. Old versions keep loading; unreadable data is reported and never overwritten.
- Remote writes go through the existing confirmation dialogs.
- Status and ordering come from evidence, never from generated text.

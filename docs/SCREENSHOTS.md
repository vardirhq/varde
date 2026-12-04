# Screenshots

`app/src/test/java/no/vardir/varde/Screenshots.kt` renders the main screens with sample data (no network, no account)
to PNG files, so a UI change can be looked at before it reaches a phone. It runs under Robolectric on the JVM.

```sh
SHOTS_DIR=$PWD/screenshots gradle :app:testDebugUnitTest --tests 'no.vardir.varde.Screenshots'
```

Without `SHOTS_DIR` the regular test run skips these. CI renders them on every push and pull request and uploads them
as the `screenshots` artifact of the Android workflow run. If Maven Central refuses Robolectric's Android download,
set `ROBOLECTRIC_REPO_URL` to a mirror.

Limits: each screen is rendered alone, without the bottom bar; dialogs and menus are not captured; fonts and shadows
differ slightly from a device. Screens are a review aid, not compared against stored images. Try changes on a phone too.

To add a screen, extend the sample data in the fake GitHub (`respond`) and add a test that calls `shot`.

# Maintenance

How this repository is kept working without anyone watching it. Written for the scheduled Claude
task that looks after it, and readable by a person.

## What this repository is

A small, standalone Morphe patch bundle. It is **not** a fork of the official patches and must
never contain code copied from them. It holds three patches:

| Patch | App | Package | What the patch does |
|---|---|---|---|
| `Duet reminders` | YouTube | `com.google.android.youtube` | merges the extension, adds a provider, a notification listener service and `<queries>` entries to the manifest |
| `Duet reminders` | Reddit | `com.reddit.frontpage` | the same |
| `Profile archive` | Reddit | `com.reddit.frontpage` | merges its own extension, adds a provider, and adds one call to the app's network library. Not selected by default. |

The Duet reminders patches match **no code of the apps** (no fingerprints), so an app update cannot
break them. What can break them is a change on the Morphe side. That is what the upstream check
below is for.

Profile archive is different: it depends on the Reddit app itself. What it depends on, what can
break it and how that shows is written down under [Profile archive](#profile-archive) below.

Layout:

- `patches/` the patches (Kotlin) and their tests, which patch a stand-in app built in code
- `extensions/nudge/` everything of Duet reminders that runs inside the apps (Java, Android framework only), with its tests
- `extensions/archive/` everything of Profile archive that runs inside Reddit (Java, Android framework and the app's own OkHttp), with its tests
- `scripts/compat-check.sh` the check against the official bundle
- `docs/upstream-verified.json` the last official release this bundle was verified against

## Rules that must keep holding

1. **Unique names.** The extension files are `extensions/duetnudge.mpe` and
   `extensions/profilearchive.mpe`, the Java packages are `app.variablenine.nudge` and
   `app.variablenine.archive`, the Kotlin package is `app.variablenine.patches`. When two bundles
   contain a class or a file of the same name, the first one loaded silently wins.
2. **`Compatibility` names stay exactly `YouTube` and `Reddit`**, and no app versions are listed.
   Morphe Manager matches those names against the changelog to decide which app to flag.
3. **The provider authorities are `<package name>.duetnudge` and `<package name>.profilearchive`**,
   read from the manifest when the patch runs. The official GmsCore support and Clone app patches rename packages and rewrite authorities
   that start with the old name; this form follows along in either order. `SiblingSync.AUTHORITIES`
   in the extension and `YOUTUBE_PACKAGES`/`REDDIT_PACKAGES` in `ReminderSpot.kt` list the names
   the apps can end up with and must be changed together.
4. **The extensions must avoid what the official patches rewrite in every class of an app:**
   no class extending `Activity` or `Application`, no `attachBaseContext`, no `Vibrator`, no
   `PackageManager.getPackageInfo`, no `versionCode`, no installer-source getters, no
   `Resources.updateConfiguration`, no string built by appending `getPackageName()`, no literal
   `com.google` or `com.google.android.gms`. No dependencies and no XML resources either.
5. **Nothing in the extensions may crash or slow the host app.** Every callback catches its own
   failures. Nothing touches the disk before the first screen is shown. For Profile archive that
   also means: whatever goes wrong, the app gets Reddit's own answer, unchanged.
6. **No `morphe-signing.pub` in the repository unless the `MORPHE_SIGNING_KEY` secret holds the
   matching private key.** A published key with an unsigned bundle makes Morphe Manager refuse
   every release ("Key changed"). That is what silently broke updates of the 1.x fork.
7. Never force-push `main`, never rewrite or delete release commits or tags, never edit
   `patches-bundle.json`, `patches-list.json` or `CHANGELOG.md` by hand.
8. **Profile archive stays off by default** (`default = false`), and its description keeps saying
   where it sends what. It tells a third party which profiles a person looks at. That is for each
   person to switch on, not for an update to switch on for them.

## How a release happens

- `main` is the only branch that matters. A push to `main` runs `.github/workflows/release.yml`:
  tests, then semantic-release, which reads the commit subjects since the last tag, and if any of
  them releases something builds the bundle, publishes the GitHub release and commits
  `CHANGELOG.md`, `patches-bundle.json`, `patches-list.json`, `README.md` and `gradle.properties`.
  `dev` is only kept identical to `main` by the release itself, for people who switched on
  pre-releases in Morphe Manager.
- Changes go through a pull request into `main` from a `claude/...` branch. `.github/workflows/ci.yml`
  runs on the pull request. Merge with a **merge commit**, never squash: the release notes are made
  from the individual commit subjects.
- The owner does not want to merge by hand. Whoever opens a pull request here also merges it once
  CI is green.

### Commit subjects decide whether an update is announced

Morphe Manager flags an app as "has new patches" only if the newest `CHANGELOG.md` entries contain
a bullet that names the app. The bullets are the commit subjects. So:

| Kind of change | Subject |
|---|---|
| for one app | `fix(YouTube - Duet reminders): Keep the tab above the mini player`, `fix(Reddit - Profile archive): Read the new form of a post's row` |
| for both apps (shared code, which is most changes) | `fix: Tab overlaps the navigation bar in YouTube and Reddit` |
| nothing a user would notice | `chore: ...`, `docs: ...`, `ci: ...`, `test: ...`, `refactor: ...` (no release) |

`feat` gives a minor release, `fix`, `perf` and `bump` a patch release, a `!` after the type a
major one. `scripts/check-commit-subjects.py` enforces the naming in CI.
Never start a subject with "Add experimental support for": Morphe Manager skips such entries.
Do not use a `BREAKING CHANGE:` footer: everything after it, attribution lines included, ends up
in the release notes. The `!` is enough.

### A release run has to end green

The last thing a release does is copy `main` to `dev`. In 2.0.0 that step failed, after the release
itself had been published, because a `.gitattributes` file asked for line endings that the
committed `gradlew.bat` does not have, which made git see the file as changed. The file was
removed. Do not add line-ending rules back without also normalising the files they cover.
If a release run ends red, read which step failed before doing anything else: when the release was
published and only the copy to `dev` failed, `dev` is merely behind (Morphe Manager takes the
higher version of the two branches) and the next release run brings it up to date.

## The upstream check

Run whenever the official Morphe patches publish a new **stable** release (never for `-dev`
pre-releases). The scheduled task does this every day.

1. **Is there anything to do?** Compare the `version` in
   `https://raw.githubusercontent.com/MorpheApp/morphe-patches/main/patches-bundle.json` with
   `official_patches_version` in `docs/upstream-verified.json`. If they are equal, stop: nothing to do.
2. **Build and test what is on `main`:**
   `./gradlew :extensions:nudge:testDebugUnitTest :extensions:archive:testDebugUnitTest :patches:test :patches:buildAndroid`
   (needs `GITHUB_ACTOR` and `GITHUB_TOKEN` for GitHub Packages; where there is no token, CI on a
   pull request is the build).
3. **Run `scripts/compat-check.sh`**, with real apps if they can be had:
   `scripts/compat-check.sh --youtube <apk> --reddit <apk or apkm>`.
   Use the versions the new official release recommends: the first non-experimental target of
   YouTube and Reddit in the official `patches-list.json` (same raw URL, other file name).
   Unmodified app files have been found at
   `https://archive.org/download/jhc-apks/apks/com.google.android.youtube/com.google.android.youtube-<version>-all.apk`,
   `https://archive.org/download/sixstrings-apks/com.reddit.frontpage_<version>.apkm` and
   `https://d.apkpure.net/b/APK/<package>?versionCode=<code>`. Never commit an app file.
   Without app files the script still compares patcher versions and file names; say in the report
   that the combined run was skipped.
   For Reddit the script switches Profile archive on, so a Reddit version it no longer fits shows
   here as a failed patch, with the reason in `<work dir>/reddit.log`. With the Reddit app file at
   hand also run `./gradlew :patches:test -Parchive.redditApk=<base.apk>` (an `.apkm` is a zip
   archive with the `base.apk` inside). It checks more than patching itself does: see
   [Profile archive](#profile-archive).
4. **Read the official changelog** between the two versions
   (`https://raw.githubusercontent.com/MorpheApp/morphe-patches/main/CHANGELOG.md`) for anything
   that touches: the patcher or Gradle plugin version, manifest handling (GmsCore support, Clone
   app, package names, authorities, queries), changes described as applying to "all classes", the
   add-on support, or new requirements for third-party bundles.
5. **If everything passes:** record it. Update `docs/upstream-verified.json` and commit it as
   `chore: Verify against official Morphe patches vX.Y.Z` (a `chore` does not release). Pull
   request, CI green, merge.
6. **If something fails:** fix it, then release.
   - *Patcher or plugin version changed:* set the same versions in `gradle/libs.versions.toml` and
     `settings.gradle.kts` as the official repository uses, adapt the code to API changes
     (`ReminderSpot.kt` is the only code that calls the patcher), rebuild, rerun everything.
     A bundle built for a newer patcher than the user's Morphe Manager ships is unusable there, so
     do not move ahead of what the official stable release uses.
   - *A shared file or class name appeared:* rename ours.
   - *Our components are missing or the authority did not follow a rename:* read what changed in
     the official manifest handling and adapt `ReminderSpot.kt`. Update `DuetRemindersPatchTest`
     so that the stand-in for the official behaviour matches the new behaviour.
   - *Other patches now rewrite more of our classes* (`scripts/dex-diff.py` prints what they
     did): read the official patch that does it and decide whether the rewritten call still
     behaves the same for us. If not, stop using the call they hook.
   - *Profile archive failed, or its test with the real app did:* see
     [Profile archive](#profile-archive). Use a subject that names it:
     `fix(Reddit - Profile archive): ...`.
   - Commit with a subject that names the apps, for example
     `fix: Support official Morphe patches vX.Y.Z in YouTube and Reddit`, plus the updated
     `docs/upstream-verified.json` in the same pull request. CI green, merge.
7. **Confirm the release.** After merging a releasing change, wait for the Release workflow, then
   check that `patches-bundle.json` on `main` carries the new version, that the release has the
   `.mpp` attached, and that the newest `CHANGELOG.md` entry has a bullet naming YouTube and Reddit.

A run ends in exactly one of three ways: nothing to do; verified (or fixed and released), with the
version named; or blocked, with a pull request left open and a comment on it saying exactly what
changed upstream, what was tried and where it is stuck. An open pull request without such a comment
is a failed run. CI results do not always arrive as events: poll the pull request's checks until
they finish rather than waiting to be told.

## Profile archive

### How it works

- The patch adds one instruction at the start of `OkHttpClient.Builder.build()`, a call to
  `ClientHook.onClientBuild`. OkHttp keeps its own names inside Reddit, so this is found by name.
  Every network client the app builds gets one shared interceptor, first in line.
- The interceptor looks at the header `X-APOLLO-OPERATION-NAME`. For `SubmittedPostsFeedSdui` (the
  Posts tab of a profile) and `SubmittedComments` (the Comments tab) it lets Reddit answer, asks
  `arctic-shift.photon-reddit.com` for the same person's posts or comments (with
  `HttpURLConnection`, never through the app's client), merges the two by time and hands the app
  the result. Everything else passes untouched.
- For what the archive added, it asks Reddit what it says today, with the app's own questions
  `PostsByIds` and `LiveCommentsByIds` (their ids are constants in `gql/Posts.java` and
  `gql/Comments.java`). The notes in front of the rows come from that (`gql/Fate.java`).
- The app also asks `PostsByIds` for every post it shows and drops a whole answer that has a gap.
  Once the patch has put archived posts into a list, it takes the gaps out of those answers
  (`net/Hydration.java`).

### What it takes for granted, and what guards it

| What | Guarded by |
|---|---|
| The OkHttp classes, methods and fields the extension calls exist in the app | `OkHttpCheck.kt`, while patching: the patch refuses the app and names what is missing |
| The app still asks for the two lists under those names | `RowCheck.kt`, while patching |
| The app does not insist on a field in a row that the patch does not write | `RowCheck.kt`, while patching, as far as the app's reading code is recognised. What the patch writes is listed in `gql/Written.java`, and `WrittenTest` holds that list against the real output. |
| The reading code is still recognised; the other names the extension sends and looks for exist in the app; the ids of the two questions by id are still the app's | `ProfileArchiveRealAppTest`, only with an app file: `-Parchive.redditApk=<base.apk>` |
| The pages the patch writes are right in every other respect (types, the spelling of a time, numbers that fit) | The extension's tests, by what was learned from Reddit 2026.40.0. For a new version, see "Trying the app's own reading code" below. |
| Arctic Shift answers as it did | `shift/ArcticShift.java` treats everything else as "no answer". Then the lists are Reddit's alone. |
| Reddit answers the two questions by id | Not known: see "Never seen". If Reddit turns them down, the patch stops asking for ten minutes at a time and the notes fall back on the archive's word. |

A refusal while patching is the intended way for this patch to fail: nothing is broken for anyone,
and the message says what was found. It is still a failure to fix, because people who had the
patch lose it with the next Reddit version.

### When it fails

- **"The OkHttp inside this version of Reddit differs ..." with a list of what was not found.** Read
  how the named class looks in the new app, adapt the extension (`net/Bodies.java`,
  `net/Responses.java`, `net/GqlRequest.java` are the places that touch OkHttp), and set `okhttp`
  in `gradle/libs.versions.toml` to the version the app contains, so that the extension is compiled
  against what it will run with.
- **"... it insists on X in a Y".** The app's code for reading a `Y` now wants a field `X`. Find
  that code in the app: it is the class whose static initialiser lists the field names given for
  `Y` in `Written.java`. Its type and a harmless value for `X` can be read off it. Write the field
  in `gql/Posts.java` or `gql/Comments.java`, add it to `Written.java` (`WrittenTest` fails until
  both agree), and try the result on the app's own reading code.
- **"... it no longer asks for a list named X".** The app loads that tab another way. This needs
  the full work again: the new question, its variables and the form of its answer. Until then
  there is nothing to release. Say so on the pull request.
- **`ProfileArchiveRealAppTest`: "kinds whose reading code was not recognised".** The patch still
  applies, but it no longer guards that kind. Either the field names by which the code is found
  have changed (second part of the line in `Written.java`), or the app's build now puts such code
  together differently (`RowCheck.kt` describes the form it expects).
- **`ProfileArchiveRealAppTest`: "names the extension relies on and this app does not have".**
  Find out what took the name's place in the app, and where the extension uses the name.
- **`ProfileArchiveRealAppTest`: "ids of the questions by id".** The app asks `PostsByIds` or
  `LiveCommentsByIds` in a newer form. Reddit normally keeps answering the old form for a long
  time, so this is a warning, not an outage. Read the new id and the variables from the app's
  class for that question, compare them with `lookupVariables` and with what `Fate` and
  `Posts.withoutGaps` read from the answer, then change `lookupId`.
- **Arctic Shift changed or is gone.** Nothing shows while patching or in a test. People see
  "no answer from Arctic Shift" on every profile. Its interface is described at
  `https://github.com/ArthurHeitmann/arctic_shift/blob/master/api/README.md`. Reddit has announced
  the end of its public data interface for March 2027, which is what the archive is fed from.

### Trying the app's own reading code

The strongest check short of a phone, and the way the row formats were worked out in the first
place. The extension's tests write the pages the patch produces to
`extensions/archive/build/archive-samples/` (`android/` written with Android's JSON code, `jvm/`
with the build's). The app's code that reads them can be run on a computer:

1. Convert the app's dex files to jars (dex2jar) and put them on a class path together with an
   `android.jar` and a JSON library. The jars needed repairs before a Java machine would load
   them: R8 lets a caller invoke a superclass constructor on an instance of a subclass, and dex2jar
   then writes `new Superclass`. Leave bytecode verification on.
2. Find the class that has the question's name as a text (`SubmittedPostsFeedSdui`,
   `SubmittedComments`). It is the app's object for that question. Its method without parameters
   that returns the adapter type gives the reader for the whole answer.
3. Hand that reader the `data` object of a sample page through the app's own JSON reader. A page
   the app would refuse throws, and the message names the field.

### Never seen

Written down so that a report from a phone can be placed. None of this could be checked when the
patch was written: there was no phone, and no request to Reddit was made.

- What Reddit answers for the Posts tab of a profile that hides its posts: a list with only the
  line "likes to keep their posts hidden", an empty list, or no feed at all (`"profileFeed": null`).
  The extension handles all three.
- What Reddit answers when asked by id for a post or comment that is removed, deleted, or kept off
  a profile, and whether it accepts the two questions in the form the extension sends them. The
  notes are built from the fields the app's own code reads for those questions.
- How the app's screen behaves with a page that holds only the "no posts" line and the mark that
  more pages follow. From the app's code this is expected to work.
- Whether rows without a full post behind them (removed, deleted) behave well when tapped.

## Local building without a GitHub token

GitHub Packages refuses anonymous downloads. Where no token is available, the Morphe build tools
can be built from source and published to the local Maven repository instead: clone
`MorpheApp/morphe-patcher` and `MorpheApp/morphe-patches-gradle-plugin` at the versions named in
`gradle/libs.versions.toml` and `settings.gradle.kts`, run `./gradlew publishToMavenLocal` in each
(signing tasks can be disabled), then build here with `-Pgpr.user=local -Pgpr.key=none`. The
settings script already looks in the local Maven repository first. The extension tests download
the simulated Android runtime from Maven Central; where that is rate limited, pass
`-Pduet.robolectricRepo=<mirror URL>`.

## Things only the owner can do

- **Signing releases.** Run `./gradlew generateSigningKey`, commit `morphe-signing.pub`, and store
  the content of `morphe-signing.key` as the repository secret `MORPHE_SIGNING_KEY`. Both or
  neither (rule 6). Unsigned releases work fine.
- **Changing the model or the schedule of the scheduled task**, at claude.ai/code/routines.

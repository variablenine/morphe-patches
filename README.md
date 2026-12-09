# variablenine Patches

Add-on patches for [Morphe](https://morphe.software):

- **[Duet reminders](#duet-reminders)**, for YouTube and Reddit: your Claude Duet reminders inside
  the app, in a small tab at the edge of the screen that stays until you mark the reminder done.
- **[Profile archive](#profile-archive)**, for Reddit, off unless you switch it on: a person's
  profile filled with their posts and comments from the Arctic Shift archive, including what the
  profile hides and what was removed or deleted, each marked with what happened to it.

They are made to be used **together with the official Morphe patches**, not instead of them. This
bundle contains nothing else.

## Duet reminders

<p>
  <img src="docs/images/cue.png" alt="A reminder shown as a pill at the screen edge" width="220">
  <img src="docs/images/card.png" alt="The reminder card with Done, On it, Later and Drop it" width="220">
  <img src="docs/images/setup.png" alt="The setup guide" width="220">
</p>

### What it does

- Anything Claude Duet sends to your phone is kept as a reminder inside the app. Swiping the
  notification away no longer makes it disappear.
- A small still tab sits at the screen edge while something is waiting. When nothing is waiting,
  there is no tab.
- Now and then (when you open the app, when a reminder arrives, and every 15 minutes or so) the tab
  extends for a few seconds to show the top reminder and how long it has been waiting. Then it
  goes back to being a tab. It never blocks the screen and it hides during fullscreen video.
- Tap the tab for the card: **Done**, **On it** (it checks back in 20 minutes), **Later**
  (30 minutes, 2 hours, 12 hours) or **Drop it**. Done and Drop it can be undone for a few seconds.
- A reminder finished in YouTube is finished in Reddit too.
- **Quiet for 1 hour** is always one tap away, and everything about how often the tab speaks up is
  adjustable under Settings in the card.
- Everything about your reminders stays on your phone. Nothing is sent anywhere, and notifications
  from apps other than Claude Duet and Claude are never read.

## Install

1. Add this source to Morphe Manager:

   <a href="https://morphe.software/add-source?github=variablenine/morphe-patches">
     <img src=".github/assets/add-to-morphe.svg" alt="Add to Morphe" height="48">
   </a>

   or add the repository address by hand: `https://github.com/variablenine/morphe-patches`

   Keep the official Morphe source as well.
2. Switch Morphe Manager to **Expert mode** (in its settings). The simple mode patches from one
   source at a time, and you want two.
3. Patch YouTube. Leave the official patches as they are, open the **variablenine Patches** tab and
   make sure **Duet reminders** is on. Morphe will mention that several sources are selected. That
   is what you want.
4. Do the same for Reddit. **Profile archive** is in the same tab and is off. Switch it on there
   if you want it, after reading [what it sends where](#what-it-sends-where).
5. Install both.

Root "mount" installs are not supported, because the patches add components to the app, which a
mount install cannot do.

### First start of Duet reminders

Open one of the patched apps. A tab with a plus appears at the right edge. Tap it and follow the
three steps. Android needs them because it treats every app that was installed from a file as
"restricted" and greys out the notification access switch until you lift that for the app:

1. Open notification access and tap the switch for the app. Android says it is restricted. That
   is expected, and it is what makes the next step available.
2. Open the app's info page, tap the three dots at the top right, then **Allow restricted
   settings**.
3. Go back to notification access and switch it on.

The card has a button for each of those screens. **You only need to do this in one app.** The
other one picks the reminders up from it.

To see what a reminder looks like right away: tap the tab, then Settings, then **Sample reminder**.

### Good to know about Duet reminders

- The tab can be dragged up and down, and to the other edge of the screen.
- Reminders older than 36 hours stop asking for attention and move to "Older" under "Show all" in
  the card. The time can be changed, or set to never.
- Each Duet channel that sends you something gets its own switch under Settings, so a channel that
  only reports status can be turned off.
- The app that has notification access stays in memory in the background, the way every app with
  notification access does. If that bothers you, turn on "Listen only while this app is open". A
  notification that is swiped away while the app is closed is then missed.
- If reminders do not show up: check that notification access is still on (Settings in the card
  shows it), and that Duet's notifications are switched on in Android.

## Profile archive

For Reddit only, and **not selected unless you switch it on** when you patch.

Reddit lets people hide the posts and comments on their profile, all of them or community by
community. Posts and comments also go away because a moderator, a filter or Reddit took them down,
or because their author deleted them. [Arctic Shift](https://github.com/ArthurHeitmann/arctic_shift)
is a public archive that keeps a copy of what was public on Reddit. This patch puts those copies
back where they would have been:

- On a profile's **Posts** and **Comments** tabs, sorted by **New**, what the archive has is merged
  in among what Reddit lists, in order of time. A profile that hides everything shows what the
  archive has of it.
- Every row that comes from the archive starts with a note in square brackets that says what is
  known about it.

| The note | What it means |
|---|---|
| `[Not shown on profile]` | Reddit still has it and shows it by its link. It is only missing from the profile, which mostly is the person's own doing: the profile hidden, one community hidden, or everything in communities for adults hidden. |
| `[Deleted by author]` | The person deleted it. |
| `[Removed by moderators]` | Taken down by a moderator of the community, or by a bot that has a moderator's rights. |
| `[Removed by moderators, probably automatically]` | A post that was taken down within a minute of being posted. |
| `[Filtered by AutoModerator]` | Held back by the community's AutoModerator. |
| `[Removed by Reddit's filters]` | Taken down by Reddit's own filters, such as the spam filter. |
| `[Removed by Reddit]` | Taken down by Reddit itself: safety, legal demands, copyright. |
| `[Removed by moderators or a filter]` | Taken down, and not by its author. Reddit does not always say by whom, least of all for a comment. |
| `[Removed]` | Taken down for a reason this version of the patch does not know. |
| `[Removed or deleted]` | Reddit no longer has it, and nothing recorded why. |
| `[From the archive]` | Reddit could not be asked about it just then, and the archive saw nothing happen to it. |
| `..., then deleted by author` | Taken down first and deleted by its author afterwards. |
| `..., per the archive` | Reddit could not be asked just then. This is what the archive saw when it last looked. |

Where the note comes from: for everything it adds, the patch asks Reddit what it says about that
post or comment today, and puts that together with what the archive saw when it looked. Reddit's
word of today counts for more. Where the two do not settle it, the note says less instead of
guessing. **By whom** is never a name: Reddit does not publish which moderator removed something.

### What to expect

- Only the lists sorted by **New** are filled. Hot, Top and the other orders are orders only Reddit
  can make, and so is a list of posts narrowed down to a flair.
- A row shows the beginning of the text as the archive has it. Opening the row takes you to
  Reddit's own page, which shows what Reddit shows today. For something removed or deleted that is
  not the text.
- Posts marked as mature or as a spoiler are shown with their title and that mark, without text and
  without picture. Pictures are only ever loaded from Reddit's own servers.
- What Reddit refuses to show to your account at all is not shown from the archive either.
- The archive is run by one person in their spare time and paid for by donations. It is not
  complete and not always there:
  - new comments and posts reach it some hours after they were made (about five hours for comments,
    measured in December 2026), and something deleted before that never gets there;
  - its maintainer puts comments at 90 to 95 % complete since a change at Reddit in October 2026;
  - since 8 December 2026 it takes in nothing new that is marked as mature, after another change
    at Reddit (the maintainer's words, with no promise of a way around it);
  - Reddit has announced the end of the public data interface that such archives are fed from, for
    March 2027. What is in the archive by then should stay. Whether anything new will come in after
    that, its maintainer does not know yet.

  When the archive does not answer within a few seconds, the lists are Reddit's alone, and a short
  message says so.
- Things that were never public were never archived: private communities, for one.

### What it sends where

- **To Arctic Shift.** Every time you open the Posts or Comments tab of a profile, the app asks
  `arctic-shift.photon-reddit.com` for that person's posts or comments. The archive, and the
  network service it sits behind (Cloudflare), get the name of the profile and your network address.
  They do not get your Reddit account: these requests are made apart from the app's own and carry
  nothing that says who is signed in. The archive publishes no privacy policy and says nothing about
  what it logs. It is not run by Reddit and not by the author of this patch. This is why the patch
  is off unless you switch it on.
- **To Reddit.** To learn what Reddit says today about what the archive returned, the app asks
  Reddit about those posts and comments by their ids, the same way it asks about any post it
  shows. Those requests are made as you. Reddit can therefore see that your app asked about things
  it had not listed.
- Reddit's User Agreement does not allow modified apps. That holds for every patched app, whatever
  the patch. No public report of Reddit acting against someone for using a patched copy of its own
  app was found when this was written (December 2026). That is not a promise.

### If patching says the patch was not applied

Before it changes anything, the patch looks at the app in front of it: whether the network code it
hooks into is what it expects, and whether the app still reads a list the way the patch writes
its rows. A newer Reddit can differ. Patching then fails with a message that says what was found,
instead of producing an app that shows errors. Switch Profile archive off, patch again, and look
for an update of this bundle.

### State of testing

The patch was written for Reddit 2026.40.0. It has been tried, on a computer, against that app's
own code for reading Reddit's answers and applied to the real app together with the official
patches. When it was first released it had not yet been run on a phone, and what Reddit's servers
answer for a hidden profile could only be taken from descriptions. If something looks wrong, an
[issue](https://github.com/variablenine/morphe-patches/issues) with what you saw helps.

## Updates

Releases are published automatically. Morphe Manager looks for them when it starts and marks
YouTube and Reddit as having new patches when a release changes something for them. For that to
work an app has to have been patched with this source at least once.

A scheduled Claude task checks every new release of the official Morphe patches against this
bundle and publishes a fix by itself if one is needed. How that works is written down in
[docs/MAINTENANCE.md](docs/MAINTENANCE.md).

## 🩹 Patches list

<!-- PATCHES_START EXPANDED -->
> **[v2.0.3](https://github.com/variablenine/morphe-patches/releases/tag/v2.0.3)**&nbsp;&nbsp;•&nbsp;&nbsp;`main`&nbsp;&nbsp;•&nbsp;&nbsp;2 patches total
<details open>
<summary>📦 YouTube&nbsp;&nbsp;•&nbsp;&nbsp;1 patch</summary>
<br>

**Package name:** `com.google.android.youtube`

| 💊&nbsp;Patch | 📜&nbsp;Description | ⚙️&nbsp;Options |
|----------|----------------|-----------|
| [Duet reminders](#duet-reminders) | Keeps reminders from Claude Duet in a small tab at the edge of the screen until you mark them done. Meant to be used together with the official Morphe patches. Needs notification access, which the app asks for the first time it is opened. Does not work with root mount installs. |  |

</details>

<details open>
<summary>📦 Reddit&nbsp;&nbsp;•&nbsp;&nbsp;1 patch</summary>
<br>

**Package name:** `com.reddit.frontpage`

| 💊&nbsp;Patch | 📜&nbsp;Description | ⚙️&nbsp;Options |
|----------|----------------|-----------|
| [Duet reminders](#duet-reminders) | Keeps reminders from Claude Duet in a small tab at the edge of the screen until you mark them done. Meant to be used together with the official Morphe patches. Needs notification access, which the app asks for the first time it is opened. Does not work with root mount installs. |  |

</details>

<!-- PATCHES_END -->

## Building

```
./gradlew :extensions:nudge:testDebugUnitTest :extensions:archive:testDebugUnitTest :patches:test :patches:buildAndroid
scripts/compat-check.sh
```

With a Reddit app file at hand, `./gradlew :patches:test -Parchive.redditApk=<base.apk>` also applies
Profile archive to the real app and checks that the app has everything the patch relies on.

The bundle is written to `patches/build/libs/patches-<version>.mpp`. Building needs a GitHub token
with the `read:packages` scope, because the Morphe build tools are published on GitHub Packages
(see the [Morphe documentation](https://github.com/MorpheApp/morphe-documentation)).

## History

Versions 1.x of this repository were a personal fork of the complete official patch set with a few
extras. That fork was retired with version 2.0.0. Its source is still in the git history.

## 📜 License

GNU General Public License v3.0, see [LICENSE](LICENSE) and [NOTICE](NOTICE). Built from the
[Morphe patches template](https://github.com/MorpheApp/morphe-patches-template). This project is
not affiliated with or endorsed by Morphe, Anthropic, Reddit or Arctic Shift. "Claude" and "Claude
Duet" are names of Anthropic products and are used here only to say what the patches work with.

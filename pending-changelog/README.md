# Pending changelog entries

Every change a user of Chatter can notice leaves a file here, the way
[Changesets](https://github.com/changesets/changesets) does it for JavaScript projects: one file per
change instead of everyone appending to one shared list, so two branches never collide over the
changelog. The next release folds all of these files into one `CHANGELOG.md` entry, works out the
version from them, and empties this folder again.

## The format

One file per change, named after it, `kebab-case.txt`:

```text
pending-changelog/nicknames-per-channel.txt
```

Each line in it is one entry, and starts with how far that change moves the version:

```text
minor: Let chatters be given a nickname in one channel only
patch: Keep the nickname dialog from losing what was typed on rotation
```

| Level | Use it for | 1.4.2 becomes |
| --- | --- | --- |
| `major:` | a change that takes something away or breaks a habit | 2.0.0 |
| `minor:` | anything users gain — a feature, a new setting, a new provider | 1.5.0 |
| `patch:` | fixes, wording, speed or battery life people notice | 1.4.3 |

A release moves the version by the **largest** level among the pending entries, so one `minor:` in
a pile of `patch:` entries makes the whole release a minor one.

Write the entry for the person reading the changelog in the app, not for whoever reviews the diff:
what they can now do, in one line, no trailing dot, under 120 characters. `./gradlew checkChangelog`
holds you to that.

## What gets a line

A release with 37 lines of equal weight hides what is new. So the changelog counts what people
notice, not the commits that got it there:

- **Read the entries here first.** Work on something not yet released changes its entry instead of
  adding one: a fix to it fixed nothing anyone had, and a new part of it widens the line it belongs
  to.
- **One feature, one line.** Whispers that work like a messaging app are one line, not one for
  search, one for emotes and one for links. A part gets a line of its own only when someone would
  look for it by itself.
- **Fixes to the same thing merge.** Four lines about catching up on 7TV changes become "Catch up
  on 7TV changes after a lost connection, a busy chat or time in the background".
- **The reader's gain, in the app's words.** Name what they see and where to find it, never how it
  works: "Keep getting held messages and mod activity after switching between Wi-Fi and mobile
  data", not "Restart the EventSub session on a network change".
- **Nothing nobody notices.** Code changes and speed nobody feels get no line; such a commit is a
  `ref`, not a `fix` or `perf` that needs one.

## Highlights

A release with many entries opens with a few highlights, and the app keeps the full list behind
a button. A highlight sums up entries that are already there, so it moves no version:

```text
highlight: Whispers like a messaging app | One conversation per person, with search, emotes and answers from the notification
```

A title under 40 characters, ` | `, and one sentence under 120, neither with a trailing dot. Up to
five per release, for what people could not do before or a limit they kept running into, never
for a routine fix. They go into `highlights.txt` here, written just before a release from all the
pending entries; a release without one shows its entries as before. Google Play gets them first
under "What's new".

## Commands

```sh
./gradlew changelogStatus   # what is pending, and which version it would release
./gradlew checkChangelog    # are the pending entries well formed?
./gradlew releaseVersion    # fold them into CHANGELOG.md, bump the version, empty this folder
```

This README is not an entry: the release skips it and leaves it alone, which keeps the folder.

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
| `patch:` | fixes, wording, performance, anything invisible in the UI | 1.4.3 |

A release moves the version by the **largest** level among the pending entries, so one `minor:` in
a pile of `patch:` entries makes the whole release a minor one.

Write the entry for the person reading the changelog in the app, not for whoever reviews the diff:
what they can now do, in one line, no trailing dot, under 120 characters. `./gradlew checkChangelog`
holds you to that.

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

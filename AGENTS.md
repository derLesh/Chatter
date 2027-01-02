# Working on Chatter

Chatter is an Android Twitch chat client: Kotlin, Jetpack Compose, one Gradle module (`app`), no
dependency injection framework — everything long-lived is built and wired in `AppContainer`, and the
UI reaches it through view models: `MainViewModel` for the chat window, one of its own for each other
screen that needs one.

Everything in the repository and on GitHub is in English, whatever language the user writes in.

Unless you work for the maintainer (derLesh), read
[CONTRIBUTING.md](CONTRIBUTING.md#for-ai-agents) before changing anything: it lists the models whose
code is not accepted, and the `Assisted by: <model>` line every pull request description ends with.

## How the code fits together

All paths are under `app/src/main/java/me/lesh/chatter/`. A chat message goes this way:

1. `irc/IrcConnection` holds the one WebSocket to Twitch chat, `IrcMessage` parses a line.
2. `chat/ChatRepository` owns the chat of all channels and passes each line to `IncomingMessages`,
   which has it built, applies the mute list and the rules, stores it and reports mentions.
3. `chat/MessageBuilder` turns the line into a `ChatItem`. Emotes, badges and links sit in its
   `MessageBody`, built only when the message is drawn: work added there costs nothing in the
   background, work added before it runs for every message all night.
4. `chat/MessageBuffers` keeps the messages per channel and publishes a channel only while someone
   collects it.
5. `ui/chat/ChatList` shows them, `MessageRow` draws one, `MessageLine` builds its text.

Steps 2 to 4 run on one single-threaded `worker`, which is why they have no locks. State they own is
touched on it only.

- **Sending:** `ui/Composer` → `ChatRepository.send` → `OutgoingMessages`, which shows the message
  until Twitch confirms it. Slash commands go to `CommandExecutor` and Twitch's API, `net/HelixApi`.
- **What IRC does not carry,** such as AutoMod holds and mod actions, comes over `eventsub/`:
  `EventSubPlan` decides what to subscribe to, `ChatRepository` handles the events.
- **In the background** `service/ChatService` keeps the process and the connection alive, and
  `ChatNotifier` shows the notifications.
- **Settings and other preference stores** go through a `storage/KeepingStore`, which survives a
  failed write. `AppContainer` creates one instance per file, and everyone has to use that one.

## When a change is done

1. **Its skills were loaded,** by hand where they did not load by themselves: `interface-text` before
   the first text people read, changelog entries included, and `code-comments` before the commit, for
   every commit with Kotlin in it. Without these skills, read
   [docs/writing/rules.md](docs/writing/rules.md) and the comment rule below instead.
2. **It has a changelog entry** if its commit is a `feat`, `fix` or `perf` (see
   [Changelog entries](#changelog-entries)).
3. **The checks pass:** `./gradlew spotlessApply`, which formats the files you changed, then
   `.github/scripts/check.sh`. It runs all unit tests, and lint and detekt on what changed since
   master, like CI does on a pull request; a new finding fails both. Before a push straight to master
   it is `check.sh --all`. Checks in several worktrees take turns, so one may wait for another first,
   and needs a longer timeout for that. Between edits run only what the change touches
   (`./gradlew :app:testDebugUnitTest --tests '*DevLinkTest'`).
4. **You saw it on the phone.** Install it and open the screen it touches with a dev link:
   ```sh
   ./gradlew :app:installDebug && adb shell am start -n me.lesh.chatter.dev/me.lesh.chatter.MainActivity -d chatter-dev://settings/storage
   ```
   `ui/DevLink.kt` lists the links, one for nearly every screen.
5. **An emulator you started is shut down:** `adb -s <serial> emu kill`. Each one holds 2–3 GB of
   memory until then.

**Search with `git grep`,** which leaves out `app/build` and its 2.5 GB. A plain `grep -r` or `find`
from the root reads all of it.

## Changelog entries

A change users notice leaves one file in `pending-changelog/`, in the same commit. For example,
`pending-changelog/nicknames-per-channel.txt`:

```text
minor: Let chatters be given a nickname in one channel only
```

Read [pending-changelog/README.md](pending-changelog/README.md) and the entries already there before
writing one: work on something not yet released changes its entry instead of adding a second. The
README also has the highlights, which are written when preparing a release.

## Commit messages

Every subject is `type(scope): what changed`, in the imperative, with no trailing dot and at most
100 characters. It describes the change to the app — "move the block list into a page of its own",
not "add blocklist page":

```text
feat(chat): count down in the input while timed out
ref(irc): move tag parsing into its own class
build!: move the app id and packages to me.lesh.chatter
```

| Type | For |
| --- | --- |
| `feat` | something users can now do |
| `fix` | something that was broken for users |
| `perf` | faster, lighter on the battery or memory, where users notice |
| `ref` | code changed, users notice nothing |
| `docs` | README, AGENTS.md, docs/, comments only |
| `test` | tests only |
| `build` | Gradle, dependencies, checksums, the app id |
| `ci` | workflows and their scripts |
| `chore` | anything else nobody using the app notices: releases |
| `revert` | undoing an earlier commit |

The scope is optional and names the part of the app in lower case: `chat`, `irc`, `emotes`,
`settings`, `notifications`, `release`, `deps`. A `!` before the colon marks a change that takes
something away. Master takes pushes directly and CI checks the subject only afterwards, so get it
right before committing.

A pull request is squashed into one commit with its title as the subject, so the title follows these
rules and the commits on the branch are free form. Push a review fix as a commit of its own instead
of amending and force-pushing, and stack pull requests when a change is too big for one.

A screenshot for a pull request or an issue shows the change and nothing else: crop out the status
bar, other chatters, messages and channel names. The text names no channels either.

## How Chatter behaves

- **It stays connected in the background.** Every joined channel keeps receiving everything, so it
  is all there on return. Battery work saves on per-message work, drawing and other wakeups; the
  channels, the connection and live messages stay as they are. History is fetched on the first join
  and after a real reconnect only.
- **Fast, but small.** A cache on the phone is fine when it stays small and bounded, is deleted
  with what it belongs to (a removed channel takes its files along), and shows up under Settings →
  Storage. Say how big it gets when proposing one.
- **Sheets, not dialogs.** Confirmations and questions are bottom sheets built on `FormSheet`, like
  `ConfirmUnblockSheet`.
- **Wide screens show one chat.** On foldables, tablets and in landscape a second pane only appears
  when the user opens one. App-wide buttons such as the inbox and settings sit at the top right.
- **Short texts, in Chatter's words.** Everything people read in the app, from labels to changelog
  lines and the privacy policy, follows [docs/writing/rules.md](docs/writing/rules.md) and uses
  the words in [docs/writing/terms.md](docs/writing/terms.md).
- **The declarations follow the app.** When the app's network or storage behaviour changes,
  `docs/privacy-policy.html` and `docs/play-store/data-safety.md` change with it; a stale one is a
  policy violation. `docs/play-store/` exists only on the maintainer's machine: without it, say in
  the pull request what has to change there.
- **Asking for support and assistants are off on purpose.** The comments on `sponsoring` and
  `assistantAccess` in `app/build.gradle.kts` say why, and what turning them on takes.

## Code conventions

- **Both locales.** Every user-visible string lives in `app/src/main/res/values/strings.xml` *and*
  `values-de/strings.xml`.
- **Names explain what.** `unreadMentions`, `markChannelRead`, `retryMissing` rather than `count`,
  `update`, `handle`. If a name needs a comment to say what it holds or does, rename it first.
- **Comments say why, in a line or three,** in short sentences and everyday words: the Twitch quirk,
  the Compose limitation, the choice between two designs. They describe the code as it is now;
  history belongs in the commit. KDoc goes on types and on functions whose name does not say it all.
- **A screen gets a view model of its own** through `screenViewModel` in `ui/ScreenViewModels.kt`, with
  only what it needs in its constructor, not the `AppContainer`. It is gone once its screen closes,
  so what must still finish then runs in `AppContainer.scope`. Settings pages that only show and
  change settings share `SettingsViewModel`.
- **`MainViewModel` is the chat window's:** the input, the pages and what one screen asks another to
  open. State with rules of its own gets a class it holds, with a test, like `ChatSearchController`.
  So do actions that other screens offer too, like `ChannelActions`.
- **A new setting touches six places,** listed above the `Settings` class in `settings/Settings.kt`.
- **Log through `AppLog`, names only marked.** Users put this log into public bug reports. A name
  goes in through `AppLog.channel`, `AppLog.user` or `AppLog.hidden`, because `LogPrivacy` cleans
  links and secrets but cannot recognise a name; messages stay out entirely. What happens many times
  a minute uses `AppLog.v`, or `AppLog.v(tag) { … }` when the line takes work to put together.
- **Parsing gets a test.** Anything that reads a format — IRC tags, 7TV events, the changelog —
  gets a test in `app/src/test/`.
- **`version.properties` and `CHANGELOG.md` are generated** by `./gradlew releaseVersion` from the
  pending entries. Change those instead.

## Read more when

- **changing a layout** — the previews in `app/src/screenshotTest` render on the computer in
  seconds, for a look between edits. [docs/screenshot-tests.md](docs/screenshot-tests.md) has the
  commands and which screens get one.
- **changing `irc/`, `chat/` or `debug/`, the navigation, or what the start runs through** —
  [docs/phone-tests.md](docs/phone-tests.md) has the benchmarks, the screen tests and the baseline
  profile to run.
- **adding or updating a dependency, changing `.github/`, or releasing** —
  [docs/ci-and-release.md](docs/ci-and-release.md); a new dependency fails the build until its
  checksum is written.
- **measuring battery** — [docs/power.md](docs/power.md).
- **opening, labelling or starting an issue** — [docs/github-labels.md](docs/github-labels.md).
  Set `status: in progress` on an issue when starting it, so nobody else takes it too.
- **starting an emulator** — `.github/scripts/emulator.sh start` has one ready in seconds instead of
  minutes; [docs/phone-tests.md](docs/phone-tests.md#an-emulator-in-seconds).
- **Twitch's login page refuses the debug build**, as on an emulator — `./gradlew devLogin` logs it
  in with a token.

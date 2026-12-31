# Tests on the phone

What runs on the connected phone and not in CI: the message benchmark, the screen tests, the
files of edited and shrunk pictures and the baseline profile. [power.md](power.md) covers what Chatter costs in battery.

## What a message costs

`MessageCostBenchmark` in `app/src/androidTest` measures what one message costs on its way in —
parsing, building, the mute list, the rules, the buffer — fed a busy channel's worth of made-up
lines by `BusyChannel`. Run it before and after a change to `irc/` or `chat/`:

```sh
./gradlew :app:connectedMicrobenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.package=me.lesh.chatter.benchmark
```

It runs against the `microbenchmark` build type: the debug build, not debuggable (a debuggable app
runs unoptimized and would measure nothing a user runs), with an application id of its own,
because a connected test uninstalls what it tested afterwards.

## Buttons in rows, the emote picker's tabs and the Tab key

`RowButtonsTest` checks that the buttons of a row say whose row it is, `EmotePickerTabsTest` that no
tab of the emote picker is cut off in any width, text size or language, and `TabKeyTest` that Tab on a
real keyboard leaves the message field. Run the one that fits after a change to such a row, the
picker's tabs or the input:

```sh
./gradlew :app:connectedMicrobenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=me.lesh.chatter.ui.RowButtonsTest,me.lesh.chatter.ui.chat.EmotePickerTabsTest,me.lesh.chatter.ui.chat.TabKeyTest
```

`EmotePickerKeyboardTest`, run the same way, checks that the keyboard button of the emote picker closes
it, with a keyboard on the screen and with a real one, `UnfinishedFormsTest` that a new app icon waits
for an open form, `BlockUserSheetTest` what the search for someone to block says to a guest, and
`ChannelTabNewsTest` that a tab says what is new in it.

## Smooth scrolling

`SmoothScrollingTest` reads where the rows are drawn, frame by frame, while messages arrive: they
move into place with smooth scrolling on, and jump with it off or when many come at once. A chat that
fills the screen only then is followed too. Run it after a change to how `ChatList` follows new
messages and after a Compose update:

```sh
./gradlew :app:connectedMicrobenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=me.lesh.chatter.ui.chat.SmoothScrollingTest
```

## A chat that opens

`OpeningChatTest` reads what a chat draws from its first frame on: the newest rows first, then the
older ones above them, and none of them moves. A chat left further up, and one opened for a jump to a
message, has all its rows at once. Run it after a change to `OpeningRows` or to how `ChatList` jumps,
and after a Compose update:

```sh
./gradlew :app:connectedMicrobenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=me.lesh.chatter.ui.chat.OpeningChatTest
```

## What a log line costs

`LogCostBenchmark`, in the same package, measures what one line in the app's log costs: on the
thread that writes it, and on all of the app's threads until the line is cleaned, kept and written
to the file. Run it before and after a change to `debug/`, or to a line written many times a
minute, and put both numbers into the commit:

```sh
./gradlew :app:connectedMicrobenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=me.lesh.chatter.benchmark.LogCostBenchmark
```

The numbers end up in `LogCost.txt` under
`app/build/outputs/connected_android_test_additional_output/`.

## Screen tests

The tests in `app/src/androidTest/.../flows` check that the real activity, recreated, comes back on
the same screen and page. Run them after a change to the navigation or to what a screen keeps:

```sh
./gradlew :app:connectedMicrobenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.package=me.lesh.chatter.flows
```

They read as a guest without channels, so they need no login and no message arrives. They share
the `microbenchmark` build with the benchmark, so both commands name their package. What is
written, sent and restored is tested on the JVM instead, through `Composer` and a sender the test
controls (`ComposerFlowTest`); a new composer flow goes there.

`LeftPicturesTest` checks that only the main window deletes the pictures an ended app left behind,
as a chat bubble cannot tell which of them the main window brings back.

Only `ReadingPlaceTest` has messages: it opens two made-up channels and writes Chatter's own lines
into them, five a second, while it scrolls up, switches tabs, opens the settings, turns the
phone and leaves the app. Run it after a change to how `ChatList` follows new messages and after a
Compose update too. It needs a phone set to English.

`AnsweredWithBubbleTest` checks that writing on another device leaves the notification of a channel with a
bubble alone, as Android would delete the bubble and the text in it. Run it after a change to how
`ChatNotifier` clears mentions.

`CoveredChatTest` checks that a chat behind the settings, a picture shown full screen or a user card
is not watched, so a mention that arrives there stays unread and gets its button once the chat is back.

`UnsentWhisperAnswerTest` checks that the notification of a whisper answer that was not sent stays when
the inbox changes elsewhere, as its text is kept nowhere else. Run it after a change to how
`ChatNotifier` updates whispers.

## The buttons for missed mentions and held messages

`MissedMentionsButtonTest` opens a chat with mentions further up: the button counts them, each tap
goes to the next one, also in little room with large text and in a short chat, and scrolling to one
counts as seeing it. The button for messages AutoMod holds leads to each of them, and one on top of a
busy chat stays on screen until it is decided. Below a pinned message even the oldest one is reached,
one behind it does not count as seen, and no row moves when it comes, unfolds or goes.
Run it after a change to how `ChatList` jumps, to what counts as on screen or to `ChatButtons`:

```sh
./gradlew :app:connectedMicrobenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=me.lesh.chatter.ui.chat.MissedMentionsButtonTest
```

`NewMessagesButtonTest`, run the same way, checks what a screen reader says on the button to the newest
messages.

`JumpedMessageTest` jumps to one of the newest messages and follows it frame by frame: the new ones
carry it up to the middle and no further, also in a short chat, with the keyboard open and after the
chat was left on the way. Run it the same way after a change to how `ChatList` jumps or follows new
messages, and after a Compose update.

## Lists with the newest on top

`NewestOnTopTest` lets entries arrive in the mentions, the whispers and the mod activity: at the top
the new one is seen, further down nothing moves. Run it after a change to these lists and after a
Compose update:

```sh
./gradlew :app:connectedMicrobenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=me.lesh.chatter.ui.inbox.NewestOnTopTest
```

## Touches in a moving chat

`MovingChatTouchTest` puts fingers on a chat while messages arrive: a hold, a tap and a tap on a
link reach the message under the finger, a flick up stays up, and the chat follows again once the
finger lifts at the bottom. Run it after a change to how `ChatList` follows new messages or takes
touches, and after a Compose update:

```sh
./gradlew :app:connectedMicrobenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=me.lesh.chatter.ui.chat.MovingChatTouchTest
```

## Pictures after an outage

`PicturesAfterOutageTest` keeps a message on screen whose emote, badge, image, post and site icon
could not be loaded: they appear once their hosts answer or the network is back, and one that is gone
is not asked for again. Run it after a change to `PictureRetry.kt` or to how a row loads its
pictures, and after a Coil update:

```sh
./gradlew :app:connectedMicrobenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=me.lesh.chatter.ui.chat.PicturesAfterOutageTest
```

## New messages in conversations

`NewestInViewTest` opens the sheet of a reply conversation and a whisper conversation, both longer
than the screen: a new message comes into view for whoever is at the newest, and nobody reading
further up is moved. Run it after a change to `FollowNewest` or `ChatFollow` and after a Compose
update:

```sh
./gradlew :app:connectedMicrobenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=me.lesh.chatter.ui.chat.NewestInViewTest
```

## Where the chat goes after sending

`NewestAfterSendingTest` sends from further up, after scrolling and after a jump: the chat goes to the
newest message and follows, and a message sent elsewhere moves nothing. Run it after a change to how
`ChatList` follows new messages:

```sh
./gradlew :app:connectedMicrobenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=me.lesh.chatter.ui.chat.NewestAfterSendingTest
```

## Edited and shrunk pictures

`PictureRendererTest` reads back the files the editor writes for an upload: that what was pixelated
or painted over is gone from them, and that size, turning and picture info are right.
`PictureShrinkingTest` does the same for what a site gets while large images are shrunk, with a fake
site. Run them after a change to `upload/PictureDrawing.kt` or `upload/PictureShrinker.kt`:

```sh
./gradlew :app:connectedMicrobenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.package=me.lesh.chatter.upload
```

## The input's menu in little room

`InputMenuRoomTest` taps every entry of a mod's input menu with the height of an upright phone, one
on its side and a small split screen, with and without a reply, at the usual and the largest font
size. Run it after a change to the menu or to what lies around the message field:

```sh
./gradlew :app:connectedMicrobenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=me.lesh.chatter.ui.chat.InputMenuRoomTest
```

## Blocked people in a conversation

`BlockedInThreadTest` opens a reply conversation that answers someone blocked: their name and words
stay out until a tap asks for them. Run it after a change to `ThreadSheet` or to the line above a
reply:

```sh
./gradlew :app:connectedMicrobenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=me.lesh.chatter.ui.chat.BlockedInThreadTest
```

## What a screen reader gets

`NamedControlsTest` walks through every settings page and checks that each switch, check box, option
and slider says what it is for, and that the buttons in a list name their row. TalkBack need not be
installed. Run it after a change to the rows in `ui/settings/SettingsRows.kt`, and when a screen gets
a switch of its own:

```sh
./gradlew :app:connectedMicrobenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=me.lesh.chatter.ui.settings.NamedControlsTest
```

`ChannelBarStateTest` in `ui/channels/` checks that a channel tab says when its channel is live, and
the channel list which chat is open. Run it the same way after a change to either.

`WhisperWithoutTouchTest` checks that every whisper says who wrote it, and that the links in whispers
and on the user card open in TalkBack and with a keyboard, while a finger still opens or holds them
as before. Run it after a change to the bubbles or to `LinkStops`, and after a Compose update:

```sh
./gradlew :app:connectedMicrobenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=me.lesh.chatter.ui.inbox.WhisperWithoutTouchTest
```

## The baseline profile

The release carries two lists of what ART compiles ahead of time:

- `app/src/release/generated/` is what `./gradlew :app:generateReleaseBaselineProfile` records on
  the connected phone: the login screen of a fresh install, the start into the chat and a busy
  channel being read and scrolled.
- `app/src/main/baseline-prof.txt` is written by hand and names whole packages — the message path
  that runs all night in the background and the chat drawing — so it does not go stale when a
  method is renamed. A new hot package goes into this file.

The journeys read a busy channel as a guest, so they need no Twitch login, and the phone's own
Chatter is never touched: the builds the profile is recorded and measured on are an app of their
own (`me.lesh.chatter.profiling`), and the only ones that can be told from outside to read a
channel. `-Pandroid.testInstrumentationRunnerArguments.chatterChannel=<login>` picks another
channel when the default is offline — a chat with nothing arriving profiles next to nothing.

Generate it again before a release that changed what the start or the chat runs through: a new
screen on the way, a new kind of message, a change to the list. Then measure what it is worth and
put what `ChatBenchmark` says about the cold start and the chat frames, with the profile and
without, into the commit:

```sh
./gradlew :app:generateReleaseBaselineProfile
./gradlew :baselineprofile:connectedBenchmarkReleaseAndroidTest
./gradlew :baselineprofile:connectedBenchmarkReleaseAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=me.lesh.chatter.baselineprofile.PowerBenchmark   # per power rail; see power.md
```

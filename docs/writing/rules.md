# Writing for Chatter

Everything people read in the app: labels, hints, buttons, errors, notifications, accessibility
labels, changelog lines, the store listing and the privacy policy. The words themselves are in
[terms.md](terms.md).

## In short

1. Read each text where it appears. What the screen already shows next to it needs no repeating;
   what the reader needs and can't see has to be in it.
2. Use the word from [terms.md](terms.md), and the same word every time. Different actions keep
   different words: removing isn't deleting, blocking isn't banning.
3. Short sentences, everyday words. A Twitch word only when people who use Twitch know it.
4. Titles and option names are nouns or short phrases. A hint is one phrase of about 50 characters
   that says what changes when the option is on, best with an example: "From the first character
   instead of from 400". It is left out when the title says it. What people see as soon as they use
   the option stays out too: how to undo it, what each choice does, the steps.
5. Buttons say the action: "Delete snippet", "Delete", never "Yes" or "OK".
6. Errors lead with what failed, give the reason if it is known and the next step if there is one:
   "Couldn't reach Twitch. Check your connection."
7. Address the reader as "you" / "du", never as "we". Sentence case, no period on labels and
   buttons.
8. Say what really happens, including what is kept, lost or may already have gone through.
9. Every string exists in English and German, and each reads as if written in that language.

The `interface-text` skill holds the full rules for agents. What follows is what only Chatter adds.

## Voice

Write like someone who knows Twitch and respects the reader's time. People are here for the chat:
help them find a setting, understand what happened or decide what to do next. Friendly in
instructions, brief in confirmations, matter-of-fact about errors and moderation. "Message saved"
is enough.

## Twitch words

- Keep the words Twitch users know: emote, mod, sub, whisper, raid, timeout. Explain an unfamiliar
  feature by what it does rather than inventing a simpler name for it.
- When names disagree, Twitch's term wins for a Twitch feature, Android's for a device setting and
  the familiar messaging term for a chat action.
- A feature that needs explaining gets a Twitch example: "e.g. Write gg in xqc", "Try a command
  like !discord". A placeholder names what goes there: `<text>`, `<command>`.
- A moderation log line says who did what to whom, with the duration when known: "Alex timed out
  Sam for 5 minutes".
- Twitch doesn't always confirm that a message arrived. Say so, and don't suggest sending again
  when that could post it twice: "Twitch didn't confirm delivery. Your message may still have been
  sent."

## German

- *du*, lowercase. "Du liest als Gast mit" is the register.
- "Timeout aufheben" for the moderation action; "Stummschaltung beenden" would read as undoing a
  personal mute.

| Instead of | Write |
| --- | --- |
| Twitch hat nicht gesagt, wer im Chat ist | Die Liste der Chatter konnte nicht geladen werden |
| Das sieht nicht nach einem ganzen Token aus. Prüfe, ob du ihn ganz kopiert hast. | Der Token ist möglicherweise unvollständig. Kopiere ihn noch einmal. |
| Eine geplante Nachricht in %1$s ging nicht raus | Eine geplante Nachricht in %1$s konnte nicht gesendet werden |

## Where the text lives

- `app/src/main/res/values/strings.xml` and `values-de/strings.xml`. Follow one action through
  both: its label, hint, confirmation, notification and accessibility label.
- Settings search keywords in `SEARCH_INDEX` (`ui/settings/SettingsSearchPage.kt`) may list
  synonyms and words from the avoid column, so people find a setting by the word they type.
- Changelog lines are English only; their format is in
  [pending-changelog/README.md](../../pending-changelog/README.md).
- A string that grew gets looked at in German on a narrow screen, with a long channel name: a
  screenshot test for screens that have one, otherwise the phone.
